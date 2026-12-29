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
package io.micronaut.nats.observation;

import io.micronaut.core.annotation.Internal;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.DelegatingBeanDefinition;
import io.micronaut.inject.ExecutableMethod;
import io.micronaut.inject.ProxyBeanDefinition;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * All {@link NatsObserver} beans. A failing observer is logged, so that it never affects a message, and each
 * observation is completed once only.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
public final class NatsObservers {

    /**
     * Observes nothing.
     */
    public static final NatsObservers NONE = new NatsObservers(List.of());

    private static final Logger LOG = LoggerFactory.getLogger(NatsObservers.class);

    private static final NatsObservation UNOBSERVED = error -> { };

    private final List<NatsObserver> observers;

    /**
     * @param observers The observers
     */
    public NatsObservers(List<NatsObserver> observers) {
        this.observers = observers;
    }

    /**
     * @param definition The definition of the listener bean
     * @param method     The listener method
     * @return The name of the listener method for the observers, {@code SimpleClass.method}
     */
    public static String listenerName(BeanDefinition<?> definition, ExecutableMethod<?, ?> method) {
        return targetType(definition).getSimpleName() + "." + method.getMethodName();
    }

    /**
     * @param definition The definition of a bean
     * @return The class of the bean, for an AOP proxy the one it proxies
     */
    @SuppressWarnings("java:S1452")
    public static Class<?> targetType(BeanDefinition<?> definition) {
        BeanDefinition<?> target = definition instanceof DelegatingBeanDefinition<?> delegating
            ? delegating.getTarget()
            : definition;
        return target instanceof ProxyBeanDefinition<?> proxy ? proxy.getTargetType() : target.getBeanType();
    }

    /**
     * @param connection The name of the connection
     * @param subject    The subscribed subject
     * @param listener   The listener method
     * @return The observation of a message which a {@code @NatsListener} method is about to process
     */
    public NatsObservation listener(String connection, String subject, String listener) {
        return start(observer -> observer.listener(connection, subject, listener));
    }

    /**
     * @param connection The name of the connection
     * @param client     The client method
     * @return The observation of a message which a {@code @NatsClient} method is about to publish
     */
    public NatsObservation publish(String connection, String client) {
        return start(observer -> observer.publish(connection, client));
    }

    /**
     * @param connection The name of the connection
     * @param client     The client method
     * @return The observation of a request which a {@code @NatsClient} method is about to send
     */
    public NatsObservation request(String connection, String client) {
        return start(observer -> observer.request(connection, client));
    }

    /**
     * @param connection The name of the connection
     * @param stream     The name of the stream
     * @param consumer   The name of the consumer
     * @param listener   The listener method
     * @return The observation of a message which a JetStream listener method is about to process
     */
    public NatsObservation jetStreamListener(String connection, String stream, String consumer, String listener) {
        return start(observer -> observer.jetStreamListener(connection, stream, consumer, listener));
    }

    /**
     * @param connection The name of the connection
     * @param client     The client method
     * @return The observation of a message which a {@code @JetStreamClient} method is about to publish
     */
    public NatsObservation jetStreamPublish(String connection, String client) {
        return start(observer -> observer.jetStreamPublish(connection, client));
    }

    /**
     * @param connection The name of the connection
     * @param service    The name of the service
     * @param endpoint   The name of the endpoint
     * @return The observation of a request which a {@code @NatsService} endpoint is about to handle
     */
    public NatsObservation serviceEndpoint(String connection, String service, String endpoint) {
        return start(observer -> observer.serviceEndpoint(connection, service, endpoint));
    }

    /**
     * @param connection The name of the connection
     * @param service    The name of the service
     * @param endpoint   The name of the endpoint
     * @return The observation of a request which a {@code @NatsServiceClient} method is about to send
     */
    public NatsObservation serviceClient(String connection, String service, String endpoint) {
        return start(observer -> observer.serviceClient(connection, service, endpoint));
    }

    /**
     * @param connection The name of the connection
     * @param bucket     The name of the bucket
     * @param listener   The listener method
     * @return The observation of an entry which a {@code @KeyValueListener} method is about to process
     */
    public NatsObservation keyValueListener(String connection, String bucket, String listener) {
        return start(observer -> observer.keyValueListener(connection, bucket, listener));
    }

    /**
     * @param connection The name of the connection
     * @param bucket     The name of the bucket
     * @param listener   The listener method
     * @return The observation of an object which an {@code @ObjectStoreListener} method is about to process
     */
    public NatsObservation objectStoreListener(String connection, String bucket, String listener) {
        return start(observer -> observer.objectStoreListener(connection, bucket, listener));
    }

    /**
     * @param call  The publish or request of a client
     * @param start Starts the observation of the call
     * @param <T>   The type of the result of the call
     * @return The call, which is observed from each subscription until its outcome
     */
    public static <T> Mono<T> observed(Mono<T> call, Supplier<NatsObservation> start) {
        return Mono.defer(() -> {
            NatsObservation observation = start.get();
            return call
                .doOnSuccess(result -> observation.complete(null))
                .doOnError(error -> observation.complete(unwrap(error)))
                .doOnCancel(() -> observation.complete(new CancellationException()));
        });
    }

    private static Throwable unwrap(Throwable error) {
        Throwable cause = error.getCause();
        boolean wrapper = error instanceof CompletionException || error.getClass() == RuntimeException.class;
        return wrapper && cause != null ? unwrap(cause) : error;
    }

    private NatsObservation start(Function<NatsObserver, NatsObservation> start) {
        if (observers.isEmpty()) {
            return UNOBSERVED;
        }
        List<NatsObservation> observations = new ArrayList<>(observers.size());
        for (NatsObserver observer : observers) {
            try {
                observations.add(start.apply(observer));
            } catch (Exception | LinkageError e) {
                LOG.warn("Failed to start the observation of a NATS message with {}", observer, e);
            }
        }
        return completingOnce(observations);
    }

    private static NatsObservation completingOnce(List<NatsObservation> observations) {
        AtomicBoolean completed = new AtomicBoolean();
        return error -> {
            if (completed.compareAndSet(false, true)) {
                observations.forEach(observation -> complete(observation, error));
            }
        };
    }

    private static void complete(NatsObservation observation, @Nullable Throwable error) {
        try {
            observation.complete(error);
        } catch (Exception | LinkageError e) {
            LOG.warn("Failed to complete the observation of a NATS message", e);
        }
    }
}
