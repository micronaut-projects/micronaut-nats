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
import io.micronaut.core.type.Argument;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.nats.annotation.NatsConnection;
import io.micronaut.nats.intercept.ListenerResults;
import io.micronaut.nats.jetstream.ObjectStoreFactory;
import io.micronaut.nats.jetstream.ObjectStoreListenerRegistry;
import io.micronaut.nats.jetstream.annotation.ObjectStoreListener;
import io.micronaut.nats.jetstream.exception.ObjectStoreListenerException;
import io.micronaut.nats.jetstream.exception.ObjectStoreListenerExceptionHandler;
import io.micronaut.nats.observation.NatsObservation;
import io.micronaut.nats.observation.NatsObservers;
import io.micronaut.runtime.graceful.GracefulShutdownCapable;
import io.micronaut.runtime.graceful.GracefulShutdownConfiguration;
import io.micronaut.scheduling.TaskExecutors;
import io.nats.client.api.ObjectInfo;
import io.nats.client.api.ObjectStoreWatchOption;
import io.nats.client.api.ObjectStoreWatcher;
import io.nats.client.impl.NatsObjectStoreWatchSubscription;
import jakarta.inject.Named;
import jakarta.inject.Singleton;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;

/**
 * An {@link ExecutableMethodProcessor} that watches an object store for every method annotated with
 * {@link ObjectStoreListener}. A graceful shutdown lets the running methods finish and skips the other entries, closing
 * closes the watches at once.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
@Bean(preDestroy = "close")
public class ObjectStoreListenerAdvice
    implements ExecutableMethodProcessor<ObjectStoreListener>, ObjectStoreListenerRegistry,
    ApplicationEventListener<ShutdownEvent>, GracefulShutdownCapable, AutoCloseable {

    private final BeanContext beanContext;

    private final ObjectStoreFactory objectStoreFactory;

    private final ObjectStoreListenerExceptionHandler exceptionHandler;

    private final ExecutorService blockingExecutor;

    private final Duration gracePeriod;

    private final NatsObservers observers;

    private final BucketWatches<NatsObjectStoreWatchSubscription> watches;

    /**
     * Default constructor.
     *
     * @param beanContext        The bean context
     * @param objectStoreFactory The factory of the buckets
     * @param exceptionHandler   The exception handler to use if the listener isn't a handler
     * @param blockingExecutor   The executor to shut the watches down with
     * @param gracePeriod        How long a graceful shutdown waits for the running methods
     * @param observers          The observers of the objects
     */
    public ObjectStoreListenerAdvice(BeanContext beanContext, ObjectStoreFactory objectStoreFactory,
        ObjectStoreListenerExceptionHandler exceptionHandler,
        @Named(TaskExecutors.BLOCKING) ExecutorService blockingExecutor,
        @Property(name = GracefulShutdownConfiguration.PREFIX + ".grace-period",
            defaultValue = "15s") Duration gracePeriod,
        NatsObservers observers) {
        this.beanContext = beanContext;
        this.objectStoreFactory = objectStoreFactory;
        this.exceptionHandler = exceptionHandler;
        this.blockingExecutor = blockingExecutor;
        this.gracePeriod = gracePeriod;
        this.observers = observers;
        this.watches = new BucketWatches<>(beanContext);
    }

    @Override
    public <B> void process(BeanDefinition<B> beanDefinition, ExecutableMethod<B, ?> method) {
        try {
            listen(beanDefinition, method);
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
    }

    @Override
    public Set<String> getBuckets() {
        return getBuckets(NatsConnection.DEFAULT_CONNECTION);
    }

    @Override
    public Set<String> getBuckets(String connectionName) {
        return watches.buckets(connectionName);
    }

    @Override
    public List<NatsObjectStoreWatchSubscription> getSubscriptions(String bucket) {
        return getSubscriptions(NatsConnection.DEFAULT_CONNECTION, bucket);
    }

    @Override
    public List<NatsObjectStoreWatchSubscription> getSubscriptions(String connectionName, String bucket) {
        return watches.subscriptions(connectionName, bucket);
    }

    @Override
    public CompletionStage<?> shutdownGracefully() {
        return watches.drain(gracePeriod, blockingExecutor);
    }

    @Override
    public OptionalLong reportActiveTasks() {
        return OptionalLong.of(watches.activeTasks());
    }

    @Override
    public void onApplicationEvent(ShutdownEvent event) {
        close();
    }

    @Override
    public void close() {
        watches.close();
    }

    private <B> void listen(BeanDefinition<B> beanDefinition, ExecutableMethod<B, ?> method) {
        BucketListenerMethod<B> listener = BucketListenerMethod.of(beanDefinition, method, ObjectStoreListener.class);
        ObjectStoreWatchOption[] options =
            method.enumValues(ObjectStoreListener.class, "options", ObjectStoreWatchOption.class);
        List<ObjectStoreWatchOption> chosen = Arrays.asList(options);
        if (chosen.contains(ObjectStoreWatchOption.UPDATES_ONLY)
            && chosen.contains(ObjectStoreWatchOption.INCLUDE_HISTORY)) {
            throw listener.invalid("UPDATES_ONLY and INCLUDE_HISTORY cannot be combined");
        }
        Argument<?>[] arguments = listener.arguments();
        if (arguments.length != 1 || arguments[0].getType() != ObjectInfo.class) {
            throw listener.invalid("it must have exactly one parameter of type ObjectInfo");
        }
        B bean = beanContext.getBean(beanDefinition);
        watches.start(listener, () -> objectStoreFactory
            .getObjectStore(listener.connection(), listener.bucket())
            .watch(watcher(listener, bean), options));
    }

    private <B> ObjectStoreWatcher watcher(BucketListenerMethod<B> listener, B bean) {
        WatchDeliveries deliveries = watches.deliveries();
        return new ObjectStoreWatcher() {
            @Override
            public void watch(ObjectInfo objectInfo) {
                deliveries.deliver(results -> deliver(listener, bean, results, objectInfo));
            }

            @Override
            @SuppressWarnings("java:S1186")
            public void endOfData() {
            }
        };
    }

    private <B> void deliver(BucketListenerMethod<B> listener, B bean, ListenerResults results,
        ObjectInfo objectInfo) {
        NatsObservation observation =
            observers.objectStoreListener(listener.connection(), listener.bucket(), listener.name());
        try {
            listener.invoke(bean, results, objectInfo);
        } catch (Throwable e) {
            observation.complete(e);
            handleException(new ObjectStoreListenerException("An error occurred processing the object '"
                + objectInfo.getObjectName() + "' of the bucket '" + listener.bucket() + "' with " + listener.name(),
                e, bean, objectInfo));
            return;
        }
        observation.complete(null);
    }

    private void handleException(ObjectStoreListenerException exception) {
        if (exception.getListener() instanceof ObjectStoreListenerExceptionHandler handler) {
            handler.handle(exception);
        } else {
            exceptionHandler.handle(exception);
        }
    }

}
