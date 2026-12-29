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
package io.micronaut.nats.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.micronaut.configuration.metrics.annotation.RequiresMetrics;
import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Requires;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.nats.observation.NatsObservation;
import io.micronaut.nats.observation.NatsObserver;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.atomic.AtomicReference;

import static io.micronaut.configuration.metrics.micrometer.MeterRegistryFactory.MICRONAUT_METRICS_BINDERS;

/**
 * Times the listener methods as {@code nats.listener.duration} and {@code nats.jetstream.listener.duration}, the
 * publishes and requests of the NATS clients as {@code nats.producer.duration} and
 * {@code nats.producer.request.duration}, the publishes of the JetStream clients until their acknowledgement as
 * {@code nats.jetstream.producer.duration}, the requests of the service endpoints as {@code nats.service.duration}, the
 * calls of the service clients as {@code nats.service.client.duration} and the bucket listener methods as
 * {@code nats.jetstream.keyvalue.listener.duration} and {@code nats.jetstream.objectstore.listener.duration}. The timers
 * are tagged with the {@code result}, {@code success} or {@code failure}, and the {@code exception}, which is
 * {@code none} on success.
 * Disable them with {@code micronaut.metrics.binders.nats.enabled: false}.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
@RequiresMetrics
@Requires(property = MICRONAUT_METRICS_BINDERS + ".nats.enabled", notEquals = StringUtils.FALSE)
final class MicrometerNatsObserver implements NatsObserver {

    private static final String CONNECTION = "connection";
    private static final String LISTENER = "listener";
    private static final String CLIENT = "client";
    private static final String SERVICE = "service";
    private static final String ENDPOINT = "endpoint";

    private final BeanProvider<MeterRegistry> meterRegistryProvider;

    private final AtomicReference<@Nullable MeterRegistry> meterRegistry = new AtomicReference<>();

    MicrometerNatsObserver(BeanProvider<MeterRegistry> meterRegistryProvider) {
        this.meterRegistryProvider = meterRegistryProvider;
    }

    @Override
    public NatsObservation listener(String connection, String subject, String listener) {
        return time("nats.listener.duration",
            Tags.of(CONNECTION, connection, "subject", subject, LISTENER, listener));
    }

    @Override
    public NatsObservation publish(String connection, String client) {
        return time("nats.producer.duration", Tags.of(CONNECTION, connection, CLIENT, client));
    }

    @Override
    public NatsObservation request(String connection, String client) {
        return time("nats.producer.request.duration", Tags.of(CONNECTION, connection, CLIENT, client));
    }

    @Override
    public NatsObservation jetStreamListener(String connection, String stream, String consumer, String listener) {
        return time("nats.jetstream.listener.duration",
            Tags.of(CONNECTION, connection, "stream", stream, "consumer", consumer, LISTENER, listener));
    }

    @Override
    public NatsObservation jetStreamPublish(String connection, String client) {
        return time("nats.jetstream.producer.duration", Tags.of(CONNECTION, connection, CLIENT, client));
    }

    @Override
    public NatsObservation serviceEndpoint(String connection, String service, String endpoint) {
        return time("nats.service.duration", serviceTags(connection, service, endpoint));
    }

    @Override
    public NatsObservation serviceClient(String connection, String service, String endpoint) {
        return time("nats.service.client.duration", serviceTags(connection, service, endpoint));
    }

    @Override
    public NatsObservation keyValueListener(String connection, String bucket, String listener) {
        return time("nats.jetstream.keyvalue.listener.duration", bucketTags(connection, bucket, listener));
    }

    @Override
    public NatsObservation objectStoreListener(String connection, String bucket, String listener) {
        return time("nats.jetstream.objectstore.listener.duration", bucketTags(connection, bucket, listener));
    }

    private static Tags bucketTags(String connection, String bucket, String listener) {
        return Tags.of(CONNECTION, connection, "bucket", bucket, LISTENER, listener);
    }

    private static Tags serviceTags(String connection, String service, String endpoint) {
        return Tags.of(CONNECTION, connection, SERVICE, service, ENDPOINT, endpoint);
    }

    private NatsObservation time(String name, Tags tags) {
        MeterRegistry registry = registry();
        Timer.Sample sample = Timer.start(registry);
        return error -> sample.stop(registry.timer(name, tags.and(outcome(error))));
    }

    private MeterRegistry registry() {
        MeterRegistry registry = meterRegistry.get();
        if (registry == null) {
            registry = meterRegistryProvider.get();
            meterRegistry.set(registry);
        }
        return registry;
    }

    private static Tags outcome(@Nullable Throwable error) {
        if (error == null) {
            return Tags.of("result", "success", "exception", "none");
        }
        String simpleName = error.getClass().getSimpleName();
        return Tags.of("result", "failure",
            "exception", simpleName.isEmpty() ? error.getClass().getName() : simpleName);
    }
}
