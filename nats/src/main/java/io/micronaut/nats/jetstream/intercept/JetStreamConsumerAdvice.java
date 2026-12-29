/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.nats.jetstream.intercept;

import io.micronaut.context.BeanContext;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.Property;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.ShutdownEvent;
import io.micronaut.context.processor.ExecutableMethodProcessor;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.bind.BoundExecutable;
import io.micronaut.core.bind.DefaultExecutableBinder;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.messaging.Acknowledgement;
import io.micronaut.messaging.exceptions.MessageListenerException;
import io.micronaut.nats.annotation.NatsConnection;
import io.micronaut.nats.bind.NatsBinderRegistry;
import io.micronaut.nats.intercept.ListenerResults;
import io.micronaut.nats.jetstream.ConsumerResolver;
import io.micronaut.nats.jetstream.JetStreamConsumerRegistry;
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer;
import io.micronaut.nats.jetstream.annotation.JetStreamListener;
import io.micronaut.nats.jetstream.exception.JetStreamListenerException;
import io.micronaut.nats.jetstream.exception.JetStreamListenerExceptionHandler;
import io.micronaut.nats.observation.NatsObservation;
import io.micronaut.nats.observation.NatsObservers;
import io.micronaut.runtime.graceful.GracefulShutdownCapable;
import io.micronaut.runtime.graceful.GracefulShutdownConfiguration;
import io.micronaut.scheduling.TaskExecutors;
import io.nats.client.BaseConsumeOptions;
import io.nats.client.Connection;
import io.nats.client.ConsumeOptions;
import io.nats.client.ConsumerContext;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.Message;
import io.nats.client.MessageConsumer;
import io.nats.client.api.AckPolicy;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.ConsumerInfo;
import io.nats.client.api.ConsumerPauseResponse;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.stream.Collectors;

/**
 * An {@link ExecutableMethodProcessor} which consumes the JetStream consumers of the methods of
 * {@link JetStreamListener} beans annotated with {@link JetStreamConsumer}. A graceful shutdown processes the buffered
 * messages, closing closes the consumers at once. It is the {@link JetStreamConsumerRegistry} too.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
@Bean(preDestroy = "close")
public class JetStreamConsumerAdvice implements ExecutableMethodProcessor<JetStreamListener>,
    ApplicationEventListener<ShutdownEvent>, GracefulShutdownCapable, JetStreamConsumerRegistry, AutoCloseable {

    private static final Duration MINIMUM_EXPIRES = Duration.ofMillis(BaseConsumeOptions.MIN_EXPIRES_MILLS);

    private final BeanContext beanContext;
    private final ConsumerResolver consumerResolver;
    private final NatsBinderRegistry binderRegistry;
    private final JetStreamListenerExceptionHandler exceptionHandler;
    private final ExecutorService blockingExecutor;
    private final Duration gracePeriod;
    private final NatsObservers observers;
    private final List<JetStreamConsumerState> consumers = new CopyOnWriteArrayList<>();

    /**
     * Default constructor.
     *
     * @param beanContext      The bean context
     * @param consumerResolver The resolver of the consumers
     * @param binderRegistry   The registry to bind arguments to the method
     * @param exceptionHandler The exception handler to use if the listener isn't a handler
     * @param blockingExecutor The executor to shut the consumers down with
     * @param gracePeriod      How long a graceful shutdown processes the buffered messages
     * @param observers        The observers of the messages
     */
    public JetStreamConsumerAdvice(BeanContext beanContext,
                                   ConsumerResolver consumerResolver,
                                   NatsBinderRegistry binderRegistry,
                                   JetStreamListenerExceptionHandler exceptionHandler,
                                   @Named(TaskExecutors.BLOCKING) ExecutorService blockingExecutor,
                                   @Property(name = GracefulShutdownConfiguration.PREFIX + ".grace-period",
                                       defaultValue = "15s") Duration gracePeriod,
                                   NatsObservers observers) {
        this.beanContext = beanContext;
        this.consumerResolver = consumerResolver;
        this.binderRegistry = binderRegistry;
        this.exceptionHandler = exceptionHandler;
        this.blockingExecutor = blockingExecutor;
        this.gracePeriod = gracePeriod;
        this.observers = observers;
    }

    @Override
    public <B> void process(BeanDefinition<B> beanDefinition, ExecutableMethod<B, ?> method) {
        if (!method.hasAnnotation(JetStreamConsumer.class)) {
            return;
        }
        try {
            consume(beanDefinition, method);
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
    }

    @Override
    public CompletionStage<?> shutdownGracefully() {
        return CompletableFuture.allOf(consumers.stream()
            .map(state -> state.drain(gracePeriod))
            .toArray(CompletableFuture[]::new));
    }

    @Override
    public OptionalLong reportActiveTasks() {
        return OptionalLong.of(consumers.stream().mapToLong(JetStreamConsumerState::activeTasks).sum());
    }

    @Override
    public MessageConsumer getMessageConsumer(String name) {
        ConsumerResolver.Reference reference = locate(name);
        return getMessageConsumer(reference.connection(), reference.stream(), reference.name());
    }

    @Override
    public MessageConsumer getMessageConsumer(String connection, String stream, String name) {
        return consumers.stream()
            .filter(state -> state.consumes(connection, stream, name))
            .findFirst()
            .flatMap(JetStreamConsumerState::messageConsumer)
            .orElseThrow(() -> new IllegalArgumentException("No listener method consumes the "
                + new ConsumerResolver.Reference(connection, stream, name).describe()));
    }

    @Override
    public ConsumerContext getConsumerContext(String name) {
        ConsumerResolver.Reference reference = locate(name);
        return getConsumerContext(reference.connection(), reference.stream(), reference.name());
    }

    @Override
    public ConsumerContext getConsumerContext(String connection, String stream, String name) {
        return consumerResolver.durableContext(new ConsumerResolver.Reference(connection, stream, name));
    }

    @Override
    public Set<String> getConsumerNames() {
        return getConsumerNames(NatsConnection.DEFAULT_CONNECTION);
    }

    @Override
    public Set<String> getConsumerNames(String connection) {
        return consumerResolver.names(connection, listening());
    }

    @Override
    public ConsumerPauseResponse pause(String name, ZonedDateTime until) throws JetStreamApiException, IOException {
        ConsumerResolver.Reference reference = locate(name);
        return pause(reference.connection(), reference.stream(), reference.name(), until);
    }

    @Override
    public ConsumerPauseResponse pause(String connection, String stream, String name, ZonedDateTime until)
        throws JetStreamApiException, IOException {
        return management(connection, stream, name).pauseConsumer(stream, name, until);
    }

    @Override
    public boolean resume(String name) throws JetStreamApiException, IOException {
        ConsumerResolver.Reference reference = locate(name);
        return resume(reference.connection(), reference.stream(), reference.name());
    }

    @Override
    public boolean resume(String connection, String stream, String name)
        throws JetStreamApiException, IOException {
        return management(connection, stream, name).resumeConsumer(stream, name);
    }

    @Override
    public ConsumerInfo reset(String name) throws JetStreamApiException, IOException {
        ConsumerResolver.Reference reference = locate(name);
        return reset(reference.connection(), reference.stream(), reference.name());
    }

    @Override
    public ConsumerInfo reset(String connection, String stream, String name)
        throws JetStreamApiException, IOException {
        return management(connection, stream, name).resetConsumer(stream, name);
    }

    @Override
    public ConsumerInfo reset(String name, long sequence) throws JetStreamApiException, IOException {
        ConsumerResolver.Reference reference = locate(name);
        return reset(reference.connection(), reference.stream(), reference.name(), sequence);
    }

    @Override
    public ConsumerInfo reset(String connection, String stream, String name, long sequence)
        throws JetStreamApiException, IOException {
        return management(connection, stream, name).resetConsumer(stream, name, sequence);
    }

    /**
     * @return The consumers of the listener methods which are not ordered
     */
    public Set<ConsumerResolver.Reference> durableConsumers() {
        return listening().stream()
            .filter(consumer -> consumer.configuration() != null)
            .map(consumer -> new ConsumerResolver.Reference(consumer.connection(), consumer.stream(), consumer.name()))
            .collect(Collectors.toSet());
    }

    @Override
    public void onApplicationEvent(ShutdownEvent event) {
        close();
    }

    @PreDestroy
    @Override
    public void close() {
        consumers.forEach(JetStreamConsumerState::close);
        consumers.clear();
    }

    private List<ConsumerResolver.ResolvedConsumer> listening() {
        return consumers.stream()
            .map(JetStreamConsumerState::consumer)
            .toList();
    }

    private ConsumerResolver.Reference locate(String name) {
        return consumerResolver.locate(
            new ConsumerResolver.Reference(NatsConnection.DEFAULT_CONNECTION, null, name), listening());
    }

    private JetStreamManagement management(String connection, String stream, String name) {
        consumerResolver.requireDurable(new ConsumerResolver.Reference(connection, stream, name));
        return beanContext.getBean(JetStreamManagement.class, Qualifiers.byName(connection));
    }

    private <B> void consume(BeanDefinition<B> beanDefinition, ExecutableMethod<B, ?> method) {
        String listener = beanDefinition.getBeanType().getName() + "." + method.getMethodName();
        ConsumerResolver.Reference reference = ConsumerResolver.Reference.of(method.getAnnotationMetadata())
            .orElseThrow(() -> new MessageListenerException(
                "@JetStreamConsumer on " + listener + " requires the name of a consumer"));
        ConsumerResolver.ResolvedConsumer consumer = consumerResolver.resolve(reference);
        boolean acknowledges = hasAcknowledgement(method);
        int batchSize = method.intValue(JetStreamConsumer.class, "batchSize").orElse(0);
        validate(listener, consumer, acknowledges, batchSize);

        B bean = beanContext.getBean(beanDefinition);
        Connection connection = beanContext.getBean(Connection.class, Qualifiers.byName(consumer.connection()));
        ConsumerConfiguration configuration = consumer.configuration();
        boolean autoAck = !acknowledges && configuration != null && configuration.getAckPolicy() != AckPolicy.None;

        String listenerName = NatsObservers.listenerName(beanDefinition, method);
        ListenerResults results = new ListenerResults(beanContext.getConversionService());
        JetStreamConsumerState state =
            new JetStreamConsumerState(connection, consumer, connection.createDispatcher(), blockingExecutor, results);
        consumers.add(state);
        try {
            state.start(consumeOptions(batchSize, configuration),
                message -> handle(method, bean, message, autoAck, results, observers.jetStreamListener(
                    consumer.connection(), consumer.stream(), consumer.name(), listenerName)));
        } catch (IOException | JetStreamApiException e) {
            throw new MessageListenerException(
                "Could not consume the " + consumer.describe() + " with " + listener + ": " + e.getMessage(), e);
        }
    }

    private <B> void handle(ExecutableMethod<B, ?> method,
                            B bean,
                            Message message,
                            boolean autoAck,
                            ListenerResults results,
                            NatsObservation observation) {
        try {
            CompletableFuture<Object> suspended = method.isSuspend() ? new CompletableFuture<>() : null;
            DefaultExecutableBinder<Message> binder = suspended == null
                ? new DefaultExecutableBinder<>() : ListenerResults.continuationBinder(method, suspended);
            BoundExecutable<B, ?> executable = binder.bind(method, binderRegistry, message);
            results.await(executable.invoke(bean), suspended);
        } catch (Throwable e) {
            observation.complete(e);
            handleException(new JetStreamListenerException(
                "An error occurred processing the message", e, bean, message));
            return;
        }
        if (autoAck) {
            acknowledge(message, observation);
        }
        observation.complete(null);
    }

    private static void acknowledge(Message message, NatsObservation observation) {
        try {
            message.ack();
        } catch (RuntimeException | Error e) {
            observation.complete(e);
            throw e;
        }
    }

    private void handleException(JetStreamListenerException exception) {
        if (exception.getListener() instanceof JetStreamListenerExceptionHandler handler) {
            handler.handle(exception);
        } else {
            exceptionHandler.handle(exception);
        }
    }

    private void validate(String listener,
                          ConsumerResolver.ResolvedConsumer consumer,
                          boolean acknowledges,
                          int batchSize) {
        if (consumers.stream()
            .anyMatch(state -> state.consumes(consumer.connection(), consumer.stream(), consumer.name()))) {
            throw invalid(listener, consumer, "is already consumed by another listener method");
        }
        if (batchSize < 0) {
            throw invalid(listener, consumer, "can not be consumed with a negative batchSize of " + batchSize);
        }
        ConsumerConfiguration configuration = consumer.configuration();
        if (configuration == null) {
            if (acknowledges) {
                throw invalid(listener, consumer,
                    "is ordered, its messages are not acknowledged, so the method can not have an Acknowledgement");
            }
            return;
        }
        if (configuration.getAckPolicy() == AckPolicy.All && !acknowledges) {
            throw invalid(listener, consumer, "has the ack policy 'all', so the method needs an Acknowledgement");
        }
        if (configuration.getDeliverSubject() != null) {
            throw invalid(listener, consumer, "is a push consumer, which is not supported");
        }
        List<String> priorityGroups = configuration.getPriorityGroups();
        if (priorityGroups != null && !priorityGroups.isEmpty()) {
            throw invalid(listener, consumer, "has priority groups, which are not supported");
        }
        long maxBatch = configuration.getMaxBatch();
        if (maxBatch > 0 && batchSize > maxBatch) {
            throw invalid(listener, consumer,
                "has a max-batch of " + maxBatch + ", which is less than the batchSize of " + batchSize);
        }
        Duration maxExpires = configuration.getMaxExpires();
        if (isPositive(maxExpires) && maxExpires.compareTo(MINIMUM_EXPIRES) < 0) {
            throw invalid(listener, consumer, "has a max-expires below 1s, which can not be consumed");
        }
    }

    private static MessageListenerException invalid(String listener,
                                                    ConsumerResolver.ResolvedConsumer consumer,
                                                    String problem) {
        return new MessageListenerException(
            "Invalid listener method " + listener + ": the " + consumer.describe() + " " + problem);
    }

    private static boolean hasAcknowledgement(ExecutableMethod<?, ?> method) {
        return Arrays.stream(method.getArguments())
            .anyMatch(argument -> Acknowledgement.class.isAssignableFrom(argument.getType()));
    }

    private static ConsumeOptions consumeOptions(int batchSize, @Nullable ConsumerConfiguration configuration) {
        long messages = batchSize > 0 ? batchSize : BaseConsumeOptions.DEFAULT_MESSAGE_COUNT;
        long expiresIn = BaseConsumeOptions.DEFAULT_EXPIRES_IN_MILLIS;
        if (configuration != null) {
            if (configuration.getMaxBatch() > 0) {
                messages = Math.min(messages, configuration.getMaxBatch());
            }
            if (isPositive(configuration.getMaxExpires())) {
                expiresIn = Math.min(expiresIn, configuration.getMaxExpires().toMillis());
            }
        }
        return ConsumeOptions.builder()
            .batchSize((int) messages)
            .expiresIn(expiresIn)
            .build();
    }

    private static boolean isPositive(@Nullable Duration duration) {
        return duration != null && duration.isPositive();
    }
}
