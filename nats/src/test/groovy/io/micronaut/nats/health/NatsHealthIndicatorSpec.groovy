package io.micronaut.nats.health


import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Bean
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Primary
import io.micronaut.context.annotation.Requires
import io.micronaut.context.annotation.Value
import io.micronaut.health.HealthStatus
import io.micronaut.management.health.indicator.HealthResult
import io.micronaut.nats.AbstractNatsTest
import io.nats.client.Connection
import io.nats.client.Nats
import jakarta.inject.Named
import jakarta.inject.Singleton
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import reactor.core.publisher.Mono

/**
 *
 * @author jgrimm
 */
class NatsHealthIndicatorSpec extends AbstractNatsTest {

    void "test nats health indicator"() {
        given:
        ApplicationContext context = startContext()

        when:
        NatsHealthIndicator healthIndicator = context.getBean(NatsHealthIndicator)
        HealthResult result = Mono.from(healthIndicator.result).block()

        then:
        result.status == HealthStatus.UP
        result.details.servers[0] == "nats://localhost:${natsContainer.getMappedPort(4222)}".toString()

        cleanup:
        context.close();
    }

    void "test nats health indicator status down"() {
        given:
        ApplicationContext context = startContext()

        when:
        NatsHealthIndicator healthIndicator = context.getBean(NatsHealthIndicator)
        context.getBean(Connection)
        natsContainer.stop()
        HealthResult result = Mono.from(healthIndicator.result).block()

        then:
        result.status == HealthStatus.DOWN

        cleanup:
        natsContainer.start()
        context.close()
    }

    void "test every connection is reported and credentials are masked"() {
        given:
        int port = natsContainer.getMappedPort(4222)
        ApplicationContext context = startContext([
                "nats.default.addresses": ["nats://user:secret@localhost:${port}".toString()],
                "nats.broken.addresses" : ["nats://user:secret@localhost:1"]
        ])

        when:
        HealthResult result = Mono.from(context.getBean(NatsHealthIndicator).result).block()

        then:
        result.status == HealthStatus.DOWN
        result.details.servers == ["nats://***@localhost:${port}".toString()]
        result.details.connections.keySet() == ["broken", "default"] as Set
        result.details.connections.default.status == "CONNECTED"
        result.details.connections.broken.status == "DISCONNECTED"
        result.details.connections.broken.lastError.contains("localhost:1")
        !result.details.toString().contains("secret")

        cleanup:
        context.close()
    }

    void "test JetStream is checked on each connection when enabled"() {
        given: "a server with JetStream and one without"
        GenericContainer jetStreamContainer = new GenericContainer("nats:latest")
                .withExposedPorts(4222)
                .withCommand("--js")
                .waitingFor(Wait.forListeningPort())
        jetStreamContainer.start()
        ApplicationContext context = startContext([
                "nats.default.jetstream.request-timeout" : "2s",
                "nats.second.addresses"                  : ["nats://localhost:${jetStreamContainer.getMappedPort(4222)}".toString()],
                "nats.second.jetstream.request-timeout"  : "2s",
                "endpoints.health.nats.jetstream.enabled": enabled
        ])

        when:
        HealthResult result = Mono.from(context.getBean(NatsHealthIndicator).result).block()

        then:
        result.status == status
        result.details.connections.default.status == "CONNECTED"
        result.details.connections.default.jetstream?.status == withoutJetStream
        result.details.connections.second.jetstream?.status == withJetStream

        cleanup:
        context?.close()
        jetStreamContainer.stop()

        where:
        enabled | status            | withoutJetStream | withJetStream
        false   | HealthStatus.UP   | null             | null
        true    | HealthStatus.DOWN | "DOWN"           | "UP"
    }

    void "test connection beans are reported next to the configured one and an unscoped one is opened once"() {
        given:
        ApplicationContext context = startContext([
                "nats.default.addresses": ["nats://us/er:secret@localhost:1"],
                "test.nats.port"        : natsContainer.getMappedPort(4222),
                "test.unscoped"         : true
        ])
        NatsHealthIndicator healthIndicator = context.getBean(NatsHealthIndicator)
        UnscopedConnectionFactory factory = context.getBean(UnscopedConnectionFactory)

        when:
        Mono.from(healthIndicator.result).block()
        HealthResult result = Mono.from(healthIndicator.result).block()

        then:
        result.status == HealthStatus.DOWN
        result.details.connections.default.status == "DISCONNECTED"
        result.details.connections."default-2".status == "CONNECTED"
        result.details.connections.orders.status == "CONNECTED"
        !result.details.toString().contains("secret")
        factory.opened.size() == 1

        when:
        context.close()

        then:
        factory.opened[0].status == Connection.Status.CLOSED
    }

    void "test a connection that drains during the check does not hide the default connection"() {
        given:
        String address = "nats://localhost:${natsContainer.getMappedPort(4222)}"
        ApplicationContext context = startContext([
                "nats.broken.addresses"                 : [address],
                "nats.broken.jetstream.request-timeout" : "2s",
                "endpoints.health.nats.jetstream.enabled": true,
                "test.draining"                         : true
        ])

        when:
        HealthResult result = Mono.from(context.getBean(NatsHealthIndicator).result).block()

        then:
        result.status == HealthStatus.DOWN
        result.details.servers == [address]
        result.details.connections.values().any { it.jetstream?.lastError?.contains("draining") }
        result.details.connections.default.status == "CONNECTED"

        cleanup:
        context.close()
    }

    @Factory
    @Requires(property = "test.draining")
    static class DrainingConnectionFactory {

        @Singleton
        @Primary
        @Named("broken")
        Connection connection() {
            [getStatus          : { Connection.Status.CONNECTED },
             getServers         : { ["nats://broken:4222"] },
             getLastError       : { "" },
             jetStreamManagement: { options -> throw new IllegalStateException("The connection is draining") }] as Connection
        }
    }

    @Factory
    @Requires(property = "test.unscoped")
    static class UnscopedConnectionFactory {

        final List<Connection> opened = []

        @Bean(preDestroy = "close")
        Connection connection(@Value('${test.nats.port}') int port) {
            Connection connection = Nats.connect("nats://localhost:${port}")
            opened << connection
            connection
        }

        @Singleton
        @Primary
        @Named("orders")
        @Bean(preDestroy = "close")
        Connection orders(@Value('${test.nats.port}') int port) {
            Nats.connect("nats://localhost:${port}")
        }
    }
}
