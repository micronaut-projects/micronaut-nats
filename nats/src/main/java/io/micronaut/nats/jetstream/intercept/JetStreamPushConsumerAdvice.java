/*
 * Copyright 2017-2022 original authors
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
import io.micronaut.context.Qualifier;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.processor.ExecutableMethodProcessor;
import io.micronaut.core.annotation.AnnotationValue;
import io.nats.client.Connection;
import io.nats.client.Dispatcher;
import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.JetStreamSubscription;
import io.nats.client.Message;
import io.nats.client.MessageHandler;
import io.nats.client.PushSubscribeOptions;
import io.nats.client.Subscription;
import org.jspecify.annotations.NonNull;
import io.micronaut.core.bind.BoundExecutable;
import io.micronaut.core.bind.DefaultExecutableBinder;
import io.micronaut.core.naming.NameUtils;
import io.micronaut.core.util.ArrayUtils;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.messaging.Acknowledgement;
import io.micronaut.messaging.exceptions.MessageListenerException;
import io.micronaut.nats.annotation.NatsConnection;
import io.micronaut.nats.annotation.Subject;
import io.micronaut.nats.bind.NatsBinderRegistry;
import io.micronaut.nats.intercept.ListenerResults;
import io.micronaut.nats.intercept.StaticConsumerState;
import io.micronaut.nats.jetstream.PushConsumerRegistry;
import io.micronaut.nats.jetstream.annotation.JetStreamListener;
import io.micronaut.nats.jetstream.annotation.PushConsumer;
import io.micronaut.nats.jetstream.exception.JetStreamListenerException;
import io.micronaut.nats.jetstream.exception.JetStreamListenerExceptionHandler;
import io.micronaut.runtime.ApplicationConfiguration;
import io.nats.client.api.AckPolicy;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.DeliverPolicy;
import io.nats.client.api.ReplayPolicy;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * An {@link ExecutableMethodProcessor} that will process all
 * beans annotated with
 * {@link JetStreamListener}.
 * It creates and subscribes the relevant methods as consumers to Jetstream streams.
 *
 * @author Joachim Grimm
 * @since 4.0.0
 */
@Singleton
@Bean(preDestroy = "close")
public class JetStreamPushConsumerAdvice
    implements ExecutableMethodProcessor<PushConsumer>, AutoCloseable,
    PushConsumerRegistry {

    private final BeanContext beanContext;

    private final NatsBinderRegistry binderRegistry;

    private final JetStreamListenerExceptionHandler exceptionHandler;

    private final ApplicationConfiguration applicationConfiguration;

    private final Map<String, List<StaticConsumerState>> consumers = new ConcurrentHashMap<>();

    private final AtomicInteger clientIdGenerator = new AtomicInteger(10);

    /**
     * Default constructor.
     *
     * @param beanContext              The bean context
     * @param binderRegistry           The registry to bind arguments to the method
     * @param exceptionHandler         The exception handler to use if the consumer isn't a handler
     * @param applicationConfiguration The application configuration
     */
    public JetStreamPushConsumerAdvice(BeanContext beanContext, NatsBinderRegistry binderRegistry,
            JetStreamListenerExceptionHandler exceptionHandler,
            ApplicationConfiguration applicationConfiguration) {
        this.beanContext = beanContext;
        this.binderRegistry = binderRegistry;
        this.exceptionHandler = exceptionHandler;
        this.applicationConfiguration = applicationConfiguration;
    }

    @Override
    public <B> void process(BeanDefinition<B> beanDefinition, ExecutableMethod<B, ?> method) {
        final Optional<AnnotationValue<JetStreamListener>> listenerAnnotation =
                method.findAnnotation(JetStreamListener.class);
        if (listenerAnnotation.isEmpty()) {
            // Nothing to do if no consumer or subject annotation is present
            return;
        }

        final Optional<AnnotationValue<PushConsumer>> pushConsumerAnnotation =
                method.findAnnotation(PushConsumer.class);
        final Optional<AnnotationValue<Subject>> subjectAnnotation =
                method.findAnnotation(Subject.class);

        if (pushConsumerAnnotation.isEmpty()) {
            // Ignore the current method
            return;
        }
        AnnotationValue<PushConsumer> pushConsumer = pushConsumerAnnotation.get();

        // with filterSubjects the subject is optional, if set it has to be one of the filter subjects
        boolean hasFilterSubjects = ArrayUtils.isNotEmpty(pushConsumer.stringValues("filterSubjects"));
        String subject = subjectAnnotation.flatMap(a -> a.getValue(String.class))
                                          .filter(StringUtils::isNotEmpty)
                                          .orElse(null);
        if (subject == null && !hasFilterSubjects) {
            throw new MessageListenerException("In the @PushConsumer Annotation is the subject attribute"
                + " or the filterSubjects attribute missing for the method " + method);
        }
        String streamName = pushConsumer.getValue(String.class)
                                        .filter(StringUtils::isNotEmpty)
                                        .orElseThrow(() -> new MessageListenerException(
                                            "In the @PushConsumer Annotation is the "
                                                + "value attribute"
                                                + " missing for the method " + method));

        final Optional<AckPolicy> ackPolicy = pushConsumer.enumValue("ackPolicy", AckPolicy.class);

        boolean autoAck = determineAckMode(method, ackPolicy);

        String connectionName = method.stringValue(NatsConnection.class, "connection")
                                      .orElse(NatsConnection.DEFAULT_CONNECTION);

        Qualifier<Object> qualifier =
            beanDefinition.getAnnotationTypeByStereotype("javax.inject.Qualifier")
                          .map(type -> Qualifiers.byAnnotation(beanDefinition, type))
                          .orElse(null);

        Class<Object> beanType = (Class<Object>) beanDefinition.getBeanType();

        Object bean = beanContext.findBean(beanType, qualifier)
                                 .orElseThrow(() -> new MessageListenerException(
                                     "Could not find the bean to execute the method " + method));

        final String clientId = listenerAnnotation.flatMap(a -> a.stringValue("clientId"))
                                                  .filter(StringUtils::isNotEmpty)
                                                  .orElseGet(
                                                      () -> applicationConfiguration.getName()
                                                                                    .map(
                                                                                        s -> s + '-'
                                                                                            + NameUtils.hyphenate(
                                                                                            beanType.getSimpleName()))
                                                                                    .orElse(
                                                                                            "jetstream-consumer-"
                                                                                            + clientIdGenerator.incrementAndGet()));

        JetStream jetStream =
            beanContext.getBean(JetStream.class, Qualifiers.byName(connectionName));

        Connection connection =
            beanContext.getBean(Connection.class, Qualifiers.byName(connectionName));

        Dispatcher ds = connection.createDispatcher();

        // with an executor, the client would acknowledge a message before the stage of the listener is complete
        boolean ackOnCompletion = autoAck && connection.getOptions().useDispatcherWithExecutor();
        boolean ackByClient = autoAck && !ackOnCompletion;

        Set<Subscription> subscriptions = new HashSet<>();
        try {
            PushSubscribeOptions options = buildConsumerConfiguration(streamName, pushConsumer);
            MessageHandler messageHandler = messageHandler(method, bean, connection,
                ackOnCompletion && expectsAcknowledgement(connectionName, streamName, options));

            Optional<String> queueOptional = pushConsumer.stringValue("queue")
                                                         .filter(StringUtils::isNotEmpty)
                                                         .or(() -> listenerAnnotation.get()
                                                                                     .stringValue("queue")
                                                                                     .filter(StringUtils::isNotEmpty));
            if (queueOptional.isPresent()) {
                subscriptions.add(
                    jetStream.subscribe(subject, queueOptional.get(), ds, messageHandler, ackByClient,
                        options));
            } else {
                subscriptions.add(
                    jetStream.subscribe(subject, ds, messageHandler, ackByClient, options));
            }

        } catch (IOException | JetStreamApiException e) {
            handleException(new JetStreamListenerException(
                "An error occurred binding the message to the method", e, bean));
        }

        consumers.computeIfAbsent(clientId, k -> new CopyOnWriteArrayList<>())
                 .add(new StaticConsumerState(clientId, subscriptions, ds, connection));
    }

    private MessageHandler messageHandler(ExecutableMethod<?, ?> method, Object bean, Connection connection,
        boolean ackOnCompletion) {
        DefaultExecutableBinder<Message> binder = new DefaultExecutableBinder<>();
        return msg -> ListenerResults.handle(() -> {
            BoundExecutable boundExecutable = binder.bind(method, binderRegistry, msg);
            return boundExecutable == null ? null : boundExecutable.invoke(bean);
        }, connection, result -> {
            try {
                result.call();
            } catch (ListenerResults.StoppedException e) {
                handleException(new JetStreamListenerException(e.getMessage(), e, bean, msg));
                // not swallowed, as the message would be acknowledged: it is delivered again
                throw e;
            } catch (Exception e) {
                handleException(new JetStreamListenerException(
                        "An error occurred binding the message to the method", e, bean, msg));
            }
            if (ackOnCompletion) {
                msg.ack();
            }
        });
    }

    /**
     * Tells what the client checks before it acknowledges a message automatically. A durable consumer that exists
     * already keeps its policy if the annotation has none.
     */
    private boolean expectsAcknowledgement(String connectionName, String streamName, PushSubscribeOptions options)
        throws IOException, JetStreamApiException {
        if (options.isOrdered()) {
            return false;
        }
        String durable = options.getDurable();
        if (durable == null) {
            return true;
        }
        try {
            return beanContext.getBean(JetStreamManagement.class, Qualifiers.byName(connectionName))
                              .getConsumerInfo(streamName, durable)
                              .getConsumerConfiguration()
                              .getAckPolicy() != AckPolicy.None;
        } catch (JetStreamApiException e) {
            if (e.getErrorCode() == 404) {
                return true;
            }
            throw e;
        }
    }

    private boolean determineAckMode(ExecutableMethod<?, ?> method, Optional<AckPolicy> ackPolicy) {
        boolean autoAck = true;
        if (ackPolicy.isPresent()) {
            AckPolicy policy = ackPolicy.get();
            if (policy != AckPolicy.All) {
                autoAck = false;
            }
            if (policy == AckPolicy.Explicit && Arrays.stream(method.getArguments())
                                                      .noneMatch(
                                                          a -> Acknowledgement.class.isAssignableFrom(
                                                              a.getType()))) {
                throw new MessageListenerException("The ackPolicy for method " + method
                    + " is explicit. The method must have a argument of type Achnowledgement");
            }
        }
        return autoAck;
    }

    private PushSubscribeOptions buildConsumerConfiguration(String streamName,
        @NonNull AnnotationValue<PushConsumer> annotationValue) {

        ConsumerConfiguration.Builder builder = ConsumerConfiguration.builder();

        builder = annotationValue.stringValue("durable")
                                 .filter(StringUtils::isNotEmpty)
                                 .map(builder::durable)
                                 .orElse(builder);

        builder = annotationValue.enumValue("deliverPolicy", DeliverPolicy.class)
                                 .map(builder::deliverPolicy)
                                 .orElse(builder);

        builder = annotationValue.stringValue("deliverSubject")
                                 .filter(StringUtils::isNotEmpty)
                                 .map(builder::deliverSubject)
                                 .orElse(builder);

        builder = annotationValue.get("startSequence", Long.class)
                                 .filter(value -> value != Long.MIN_VALUE)
                                 .map(builder::startSequence)
                                 .orElse(builder);

        builder = annotationValue.enumValue("ackPolicy", AckPolicy.class)
                                 .map(builder::ackPolicy)
                                 .orElse(builder);

        builder = annotationValue.get("ackWait", Long.class)
                                 .filter(value -> value != Long.MIN_VALUE)
                                 .map(builder::ackWait)
                                 .orElse(builder);

        builder = annotationValue.enumValue("replayPolicy", ReplayPolicy.class)
                                 .map(builder::replayPolicy)
                                 .orElse(builder);

        builder = annotationValue.get("maxDeliver", Long.class)
                                 .filter(value -> value != Long.MIN_VALUE)
                                 .map(builder::maxDeliver)
                                 .orElse(builder);

        builder = annotationValue.stringValue("filterSubject")
                                 .filter(StringUtils::isNotEmpty)
                                 .map(builder::filterSubject)
                                 .orElse(builder);

        builder = annotationValue.get("rateLimit", Long.class)
                                 .filter(value -> value != Long.MIN_VALUE)
                                 .map(builder::rateLimit)
                                 .orElse(builder);

        builder = annotationValue.stringValue("sampleFrequency")
                                 .filter(StringUtils::isNotEmpty)
                                 .map(builder::sampleFrequency)
                                 .orElse(builder);

        builder = annotationValue.get("idleHeartbeat", Long.class)
                                 .filter(value -> value != Long.MIN_VALUE)
                                 .map(builder::idleHeartbeat)
                                 .orElse(builder);

        builder = annotationValue.get("flowControl", Long.class)
                                 .filter(value -> value != Long.MIN_VALUE)
                                 .map(builder::flowControl)
                                 .orElse(builder);

        final long[] backoff = annotationValue.longValues("backoff");
        if (backoff.length > 0 && backoff[0] != Long.MIN_VALUE) {
            builder = builder.backoff(backoff);
        }

        builder = annotationValue.booleanValue("headersOnly")
                                 .map(builder::headersOnly)
                                 .orElse(builder);

        builder = annotationValue.get("maxAckPending", Long.class)
                                 .filter(value -> value != Long.MIN_VALUE)
                                 .map(builder::maxAckPending)
                                 .orElse(builder);

        builder = annotationValue.stringValue("deliverGroup")
                                 .filter(StringUtils::isNotEmpty)
                                 .map(builder::deliverGroup)
                                 .orElse(builder);

        builder = annotationValue.stringValue("description")
                                 .filter(StringUtils::isNotEmpty)
                                 .map(builder::description)
                                 .orElse(builder);

        final String[] filterSubjects = annotationValue.stringValues("filterSubjects");
        if (ArrayUtils.isNotEmpty(filterSubjects)) {
            builder = builder.filterSubjects(filterSubjects);
        }

        ConsumerConfiguration cc = builder.build();
        return PushSubscribeOptions.builder()
                                   .stream(streamName)
                                   .durable(cc.getDurable())
                                   .configuration(cc)
                                   .ordered(annotationValue.booleanValue("ordered").orElse(false))
                                   .build();
    }

    @PreDestroy
    @Override
    public void close() {
        for (List<StaticConsumerState> consumerStates : consumers.values()) {
            for (StaticConsumerState consumerState : consumerStates) {
                consumerState.close();
            }
        }
        consumers.clear();
    }

    private void handleException(JetStreamListenerException exception) {
        Object bean = exception.getListener();
        if (bean instanceof JetStreamListenerExceptionHandler) {
            ((JetStreamListenerExceptionHandler) bean).handle(exception);
        } else {
            exceptionHandler.handle(exception);
        }
    }

    @Override
    public JetStreamSubscription newSubscription(String subject,
        PushSubscribeOptions pushSubscribeOptions, String queue)
        throws JetStreamApiException, IOException {
        JetStream jetStream =
            beanContext.getBean(JetStream.class,
                Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION));

        if (queue == null) {
            return jetStream.subscribe(subject, pushSubscribeOptions);
        } else {
            return jetStream.subscribe(subject, queue, pushSubscribeOptions);
        }
    }

    @Override
    public JetStreamSubscription newSubscription(String connectionName, String subject,
        PushSubscribeOptions pushSubscribeOptions, String queue)
        throws JetStreamApiException, IOException {
        JetStream jetStream =
            beanContext.getBean(JetStream.class, Qualifiers.byName(connectionName));
        if (queue == null) {
            return jetStream.subscribe(subject, pushSubscribeOptions);
        } else {
            return jetStream.subscribe(subject, queue, pushSubscribeOptions);
        }
    }

}
