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

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micronaut.configuration.metrics.annotation.RequiresMetrics;
import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanProvider;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.annotation.Requires;
import io.micronaut.context.event.ApplicationEventListener;
import io.micronaut.context.event.StartupEvent;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.util.StringUtils;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.nats.connect.NatsConnectionFactoryConfig;
import io.micronaut.nats.jetstream.ConsumerResolver;
import io.micronaut.nats.jetstream.intercept.JetStreamConsumerAdvice;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.TaskScheduler;
import io.nats.client.Connection;
import io.nats.client.JetStreamOptions;
import io.nats.client.api.ConsumerInfo;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static io.micronaut.configuration.metrics.micrometer.MeterRegistryFactory.MICRONAUT_METRICS_BINDERS;

/**
 * Binds the number of pending and of unacknowledged messages of the JetStream consumers to the gauges
 * {@code nats.jetstream.consumer.pending} and {@code nats.jetstream.consumer.ack.pending}. The consumers are the durable
 * ones which are declared or consumed by a listener method when the application starts. They are refreshed in the
 * background every {@code micronaut.metrics.binders.nats.consumer-info-interval}, {@code 30s} by default, and are
 * {@code NaN} while the server can not be asked. An interval of zero disables these gauges only.
 * <p>
 * Every refresh asks over the connection of that name which is active then, so that a connection which is created again
 * takes over. The gauges never open a connection themselves.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
@Singleton
@RequiresMetrics
@Requires(property = MICRONAUT_METRICS_BINDERS + ".nats.enabled", notEquals = StringUtils.FALSE)
final class JetStreamConsumerMetrics implements ApplicationEventListener<StartupEvent> {

    private static final Logger LOG = LoggerFactory.getLogger(JetStreamConsumerMetrics.class);

    private final BeanContext beanContext;
    private final ConsumerResolver consumerResolver;
    private final BeanProvider<MeterRegistry> meterRegistry;
    private final TaskScheduler scheduler;
    private final Duration interval;
    private final AtomicReference<@Nullable ScheduledFuture<?>> refreshing = new AtomicReference<>();

    JetStreamConsumerMetrics(BeanContext beanContext,
                             ConsumerResolver consumerResolver,
                             BeanProvider<MeterRegistry> meterRegistry,
                             @Named(TaskExecutors.SCHEDULED) TaskScheduler scheduler,
                             NatsMetricsConfigurationProperties configuration) {
        this.beanContext = beanContext;
        this.consumerResolver = consumerResolver;
        this.meterRegistry = meterRegistry;
        this.scheduler = scheduler;
        this.interval = configuration.getConsumerInfoInterval();
    }

    @Override
    public void onApplicationEvent(StartupEvent event) {
        if (!interval.isPositive()) {
            LOG.info("The gauges of the JetStream consumers are disabled by the consumer-info-interval of {}", interval);
            return;
        }
        try {
            start();
        } catch (Exception | LinkageError e) {
            LOG.warn("Failed to register the gauges of the JetStream consumers", e);
        }
    }

    @PreDestroy
    void stop() {
        ScheduledFuture<?> scheduled = refreshing.get();
        if (scheduled != null) {
            scheduled.cancel(true);
        }
    }

    private void start() {
        Set<ConsumerResolver.Reference> references = durableConsumers();
        if (references.isEmpty()) {
            return;
        }
        MeterRegistry registry = meterRegistry.get();
        List<MonitoredConsumer> consumers = references.stream()
            .map(reference -> monitor(registry, reference))
            .toList();
        refreshing.set(scheduler.scheduleWithFixedDelay(Duration.ZERO, interval,
            () -> consumers.forEach(consumer -> consumer.refresh(this::activeConnection))));
    }

    private Set<ConsumerResolver.Reference> durableConsumers() {
        Set<ConsumerResolver.Reference> references = new LinkedHashSet<>(consumerResolver.declaredDurables());
        for (BeanRegistration<JetStreamConsumerAdvice> advice
                : beanContext.getActiveBeanRegistrations(JetStreamConsumerAdvice.class)) {
            references.addAll(advice.bean().durableConsumers());
        }
        return references;
    }

    private MonitoredConsumer monitor(MeterRegistry registry, ConsumerResolver.Reference reference) {
        MonitoredConsumer consumer = new MonitoredConsumer(reference, jetStreamOptions(reference.connection()));
        Tags tags = Tags.of("connection", reference.connection(), "stream", reference.stream(),
            "consumer", reference.name());
        try {
            Gauge.builder("nats.jetstream.consumer.pending", consumer, source -> source.pending)
                .tags(tags)
                .register(registry);
            Gauge.builder("nats.jetstream.consumer.ack.pending", consumer, source -> source.acknowledgementPending)
                .tags(tags)
                .register(registry);
        } catch (Exception | LinkageError e) {
            LOG.warn("Failed to register the gauges of the {}", reference.describe(), e);
        }
        return consumer;
    }

    private @Nullable JetStreamOptions jetStreamOptions(String connection) {
        return beanContext.findBean(NatsConnectionFactoryConfig.class, Qualifiers.byName(connection))
            .map(NatsConnectionFactoryConfig::getJetstream)
            .map(NatsConnectionFactoryConfig.JetStreamConfiguration::toJetStreamOptions)
            .orElse(null);
    }

    private @Nullable Connection activeConnection(String name) {
        for (BeanRegistration<Connection> registration : beanContext.getActiveBeanRegistrations(Connection.class)) {
            if (name.equals(NatsConnectionMetrics.connectionName(registration.getBeanDefinition(),
                    registration.getIdentifier()))) {
                return registration.bean();
            }
        }
        return null;
    }

    private static final class MonitoredConsumer {

        private final ConsumerResolver.Reference reference;
        private final @Nullable JetStreamOptions options;
        private volatile double pending = Double.NaN;
        private volatile double acknowledgementPending = Double.NaN;

        private MonitoredConsumer(ConsumerResolver.Reference reference, @Nullable JetStreamOptions options) {
            this.reference = reference;
            this.options = options;
        }

        private void refresh(Function<String, @Nullable Connection> connections) {
            try {
                Connection connection = connections.apply(reference.connection());
                if (options != null && connection != null && connection.getStatus() == Connection.Status.CONNECTED) {
                    ConsumerInfo info = connection.jetStreamManagement(options)
                        .getConsumerInfo(reference.stream(), reference.name());
                    pending = info.getNumPending();
                    acknowledgementPending = info.getNumAckPending();
                    return;
                }
            } catch (Throwable e) {
                LOG.debug("Failed to get the information of the {}", reference.describe(), e);
            }
            pending = Double.NaN;
            acknowledgementPending = Double.NaN;
        }
    }
}
