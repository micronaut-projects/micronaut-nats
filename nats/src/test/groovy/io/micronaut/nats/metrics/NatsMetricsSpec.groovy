package io.micronaut.nats.metrics

import io.micrometer.core.instrument.Meter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.binder.MeterBinder
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.nats.jetstream.AbstractJetstreamTest
import io.nats.client.Connection
import io.nats.client.Subscription
import jakarta.inject.Singleton
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

class NatsMetricsSpec extends AbstractJetstreamTest {

    PollingConditions conditions = new PollingConditions(timeout: 10)

    void "the statistics of a connection are bound to meters"() {
        given:
        ApplicationContext context = startContext()
        Connection connection = context.getBean(Connection)
        MeterRegistry registry = context.getBean(MeterRegistry)
        Subscription subscription = connection.subscribe("metrics.traffic")
        double sent = traffic(registry, "messages", "out")
        double received = traffic(registry, "messages", "in")
        double sentBytes = traffic(registry, "bytes", "out")

        when:
        3.times { connection.publish("metrics.traffic", "abc".bytes) }
        3.times { assert subscription.nextMessage(Duration.ofSeconds(5)) != null }

        then:
        traffic(registry, "messages", "out") >= sent + 3
        traffic(registry, "messages", "in") >= received + 3
        traffic(registry, "bytes", "out") >= sentBytes + 9
        natsMeters(registry)*.id.name as Set == [
                "nats.connection.messages",
                "nats.connection.bytes",
                "nats.connection.reconnects",
                "nats.connection.dropped",
                "nats.connection.pings",
                "nats.connection.errors",
                "nats.connection.exceptions",
                "nats.connection.pending.messages",
                "nats.connection.pending.bytes"
        ] as Set
        natsMeters(registry).every { it.id.getTag("connection") == "default" }

        cleanup:
        context.close()
    }

    void "a MeterBinder of the application can use the connection, with #firstLookup.simpleName looked up first"() {
        given:
        ConnectionBinder.instances.set(0)
        ApplicationContext context = startContext(
                "connection-binder": true,
                "micronaut.metrics.binders.executor.enabled": false)

        when:
        context.getBean(firstLookup)
        Connection connection = context.getBean(Connection)
        MeterRegistry registry = context.getBean(MeterRegistry)

        then:
        ConnectionBinder.instances.get() == 1
        context.getBean(ConnectionBinder).connection.is(connection)
        registry.find("nats.connection.reconnects").functionCounter() != null

        cleanup:
        context.close()

        where:
        firstLookup << [Connection, MeterRegistry]
    }

    void "the metrics can be disabled"() {
        given:
        ApplicationContext context = startContext("micronaut.metrics.binders.nats.enabled": false)

        when:
        context.getBean(Connection).publish("metrics.traffic", "abc".bytes)

        then:
        natsMeters(context.getBean(MeterRegistry)).empty

        cleanup:
        context.close()
    }

    private static double traffic(MeterRegistry registry, String meter, String direction) {
        return registry.get("nats.connection." + meter)
                .tags("connection", "default", "direction", direction)
                .functionCounter()
                .count()
    }

    private static List<Meter> natsMeters(MeterRegistry registry) {
        return registry.meters.findAll { it.id.name.startsWith("nats.") }
    }

    @Singleton
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    @Requires(property = "connection-binder", value = "true")
    static class ConnectionBinder implements MeterBinder {

        static final AtomicInteger instances = new AtomicInteger()

        final Connection connection

        ConnectionBinder(Connection connection) {
            instances.incrementAndGet()
            this.connection = connection
        }

        @Override
        void bindTo(MeterRegistry registry) {
        }
    }

    @Factory
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    static class Registries {

        @Singleton
        SimpleMeterRegistry simpleMeterRegistry() {
            return new SimpleMeterRegistry()
        }
    }
}
