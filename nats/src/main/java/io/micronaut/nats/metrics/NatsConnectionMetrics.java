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

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micronaut.configuration.metrics.annotation.RequiresMetrics;
import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.naming.NameResolver;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.BeanIdentifier;
import io.nats.client.Connection;
import io.nats.client.Statistics;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

import static io.micronaut.configuration.metrics.micrometer.MeterRegistryFactory.MICRONAUT_METRICS_BINDERS;

/**
 * Binds the statistics of every NATS connection to the meter registry. The meters are tagged with the name of the
 * {@code connection}, and a connection which is created again replaces the meters of the previous one. Disable them
 * with {@code micronaut.metrics.binders.nats.enabled: false}.
 * <p>
 * The meters of the connections created before the application started are registered once it has started. The meter
 * registry is never looked up while a connection is created: a {@code MeterBinder} of the application may use the
 * connection, so creating the registry would create the connection again, without end.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
@RequiresMetrics
@Requires(property = MICRONAUT_METRICS_BINDERS + ".nats.enabled", notEquals = StringUtils.FALSE)
final class NatsConnectionMetrics
    implements BeanCreatedEventListener<Connection>, ApplicationEventListener<StartupEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(NatsConnectionMetrics.class);

    private static final String MESSAGES = "nats.connection.messages";
    private static final String BYTES = "nats.connection.bytes";
    private static final String DIRECTION = "direction";
    private static final String BYTES_UNIT = "bytes";

    private final BeanProvider<MeterRegistry> meterRegistryProvider;

    private final Map<String, Connection> unbound = new HashMap<>();

    private final Map<String, List<Meter>> meters = new HashMap<>();

    private @Nullable MeterRegistry meterRegistry;

    NatsConnectionMetrics(BeanProvider<MeterRegistry> meterRegistryProvider) {
        this.meterRegistryProvider = meterRegistryProvider;
    }

    @Override
    public synchronized Connection onCreated(BeanCreatedEvent<Connection> event) {
        Connection connection = event.getBean();
        String name = connectionName(event.getBeanDefinition(), event.getBeanIdentifier());
        if (meterRegistry == null) {
            unbound.put(name, connection);
        } else {
            bind(meterRegistry, name, connection);
        }
        return connection;
    }

    @Override
    public void onApplicationEvent(StartupEvent event) {
        try {
            bindTo(meterRegistryProvider.get());
        } catch (Exception | LinkageError e) {
            LOG.warn("Failed to register the meters of the NATS connections", e);
        }
    }

    private synchronized void bindTo(MeterRegistry registry) {
        meterRegistry = registry;
        unbound.forEach((name, connection) -> bind(registry, name, connection));
        unbound.clear();
    }

    private void bind(MeterRegistry registry, String name, Connection connection) {
        try {
            List<Meter> bound = meters.computeIfAbsent(name, key -> new ArrayList<>());
            bound.forEach(registry::remove);
            bound.clear();
            register(registry, connection, Tags.of("connection", name), bound);
        } catch (Exception | LinkageError e) {
            LOG.warn("Failed to register the meters of the NATS connection '{}'", name, e);
        }
    }

    static String connectionName(BeanDefinition<?> definition, BeanIdentifier identifier) {
        if (definition instanceof NameResolver resolver) {
            return resolver.resolveName().orElseGet(identifier::getName);
        }
        return identifier.getName();
    }

    private static void register(MeterRegistry registry, Connection connection, Tags tags, List<Meter> bound) {
        Tags in = tags.and(DIRECTION, "in");
        Tags out = tags.and(DIRECTION, "out");
        bound.add(counter(registry, connection, MESSAGES, in, null, Statistics::getInMsgs));
        bound.add(counter(registry, connection, MESSAGES, out, null, Statistics::getOutMsgs));
        bound.add(counter(registry, connection, BYTES, in, BYTES_UNIT, Statistics::getInBytes));
        bound.add(counter(registry, connection, BYTES, out, BYTES_UNIT, Statistics::getOutBytes));
        bound.add(counter(registry, connection, "nats.connection.reconnects", tags, null, Statistics::getReconnects));
        bound.add(counter(registry, connection, "nats.connection.dropped", tags, null, Statistics::getDroppedCount));
        bound.add(counter(registry, connection, "nats.connection.pings", tags, null, Statistics::getPings));
        bound.add(counter(registry, connection, "nats.connection.errors", tags, null, Statistics::getErrs));
        bound.add(counter(registry, connection, "nats.connection.exceptions", tags, null, Statistics::getExceptions));
        bound.add(gauge(registry, connection, "nats.connection.pending.messages", tags, null,
            Connection::outgoingPendingMessageCount));
        bound.add(gauge(registry, connection, "nats.connection.pending.bytes", tags, BYTES_UNIT,
            Connection::outgoingPendingBytes));
    }

    private static Meter counter(MeterRegistry registry,
                                 Connection connection,
                                 String name,
                                 Tags tags,
                                 @Nullable String unit,
                                 ToDoubleFunction<Statistics> value) {
        return FunctionCounter.builder(name, connection, source -> value.applyAsDouble(source.getStatistics()))
            .tags(tags)
            .baseUnit(unit)
            .register(registry);
    }

    private static Meter gauge(MeterRegistry registry,
                               Connection connection,
                               String name,
                               Tags tags,
                               @Nullable String unit,
                               ToDoubleFunction<Connection> value) {
        return Gauge.builder(name, connection, value)
            .tags(tags)
            .baseUnit(unit)
            .register(registry);
    }
}
