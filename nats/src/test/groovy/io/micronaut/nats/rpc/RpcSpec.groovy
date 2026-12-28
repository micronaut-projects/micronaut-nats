package io.micronaut.nats.rpc

import io.micronaut.context.ApplicationContext
import io.micronaut.core.serialize.exceptions.SerializationException
import io.micronaut.nats.AbstractNatsTest
import io.micronaut.nats.exception.NatsClientException
import io.micronaut.nats.exception.NatsConnectionClosingException
import io.micronaut.nats.exception.NatsNoRespondersException
import io.micronaut.nats.exception.NatsRequestException
import io.micronaut.nats.exception.NatsRequestTimeoutException
import io.nats.client.Connection
import io.nats.client.JetStreamStatusException
import io.nats.client.Subscription
import reactor.core.publisher.Mono

import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 *
 * @author jgrimm
 */
class RpcSpec extends AbstractNatsTest {

    void "test rpc call"() {
        ApplicationContext context = startContext()
        Publisher producer = context.getBean(Publisher)

        expect:
        //rpc calls
        Mono.from(producer.rpcCall("hello")).block() == "HELLO"
        Mono.from(producer.rpcCall(null)).block() == null
        producer.rpcCallAsync("hello").get(3, TimeUnit.SECONDS) == "HELLO"
        producer.rpcCallAsync(null).get(3, TimeUnit.SECONDS) == null
        producer.rpcCallAsCompletable("hello")

        // no rpc calls
        Mono.from(producer.noRpcCall("hello")).block() == null
        producer.noRpcCallMono("hello").block() == null

        cleanup:
        context.close()
    }

    void "a request without a reply fails after the timeout of #source"() {
        given:
        ApplicationContext context = startContext(options + ["rpc.short-timeout": "300ms"])
        context.getBean(Connection).subscribe("rpc.silent")
        long start = System.nanoTime()

        when:
        request(context)

        then:
        NatsRequestTimeoutException e = thrown()
        cause.isInstance(e.cause)
        Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(3)

        cleanup:
        context.close()

        where:
        source            | options                                                                                   | request                                                     || cause
        "the connection"  | ["nats.default.request-timeout": "300ms", "nats.default.request-cleanup-interval": "60s"] | { it.getBean(SilentPublisher).call("hello") }               || TimeoutException
        "the method only" | ["nats.default.request-timeout": "30s", "nats.default.request-cleanup-interval": "60s"]   | { it.getBean(SlowPublisher).callWithShortTimeout("hello") } || TimeoutException
        "jnats"           | ["nats.default.request-cleanup-interval": "200ms"]                                        | { it.getBean(SilentPublisher).call("hello") }               || CancellationException
    }

    void "the timeout of the client type takes precedence over the one of the connection"() {
        given: "jnats would give up on a request without a timeout of its own before the reply"
        ApplicationContext context = startContext(
                "nats.default.request-timeout": "300ms",
                "nats.default.request-cleanup-interval": "200ms")

        expect:
        context.getBean(PatientPublisher).call("hello") == "HELLO"

        cleanup:
        context.close()
    }

    void "a request without a responder fails with #cause.simpleName as the cause"() {
        given:
        ApplicationContext context = startContext(options)

        when:
        context.getBean(SilentPublisher).call("hello")

        then:
        NatsNoRespondersException e = thrown()
        cause.isInstance(e.cause)

        cleanup:
        context.close()

        where:
        options                                       || cause
        [:]                                           || CancellationException
        ["nats.default.report-no-responders": "true"] || JetStreamStatusException
    }

    void "requests fail when the connection is closed"() {
        given:
        ApplicationContext context = startContext()
        Connection connection = context.getBean(Connection)
        Subscription silent = connection.subscribe("rpc.silent")
        SilentPublisher publisher = context.getBean(SilentPublisher)
        CompletableFuture<String> inFlight = CompletableFuture.supplyAsync { publisher.call("hello") }
        assert silent.nextMessage(Duration.ofSeconds(3)) != null

        when:
        connection.close()
        inFlight.get(3, TimeUnit.SECONDS)

        then:
        ExecutionException e = thrown()
        e.cause instanceof NatsConnectionClosingException

        when:
        publisher.call("hello")

        then:
        thrown(NatsConnectionClosingException)

        cleanup:
        context.close()
    }

    void "a request that the client rejects fails with the reason as the cause"() {
        given:
        ApplicationContext context = startContext()
        int maxPayload = context.getBean(Connection).maxPayload

        when:
        context.getBean(SilentPublisher).call("x" * (maxPayload + 1))

        then:
        NatsRequestException e = thrown()
        e.class == NatsRequestException
        e.cause instanceof IllegalArgumentException

        cleanup:
        context.close()
    }

    void "a reply that cannot be deserialized is not a failure of the request"() {
        given:
        ApplicationContext context = startContext()

        when:
        context.getBean(NumberPublisher).call("hello")

        then:
        SerializationException e = thrown()
        !NatsRequestException.isInstance(e)

        cleanup:
        context.close()
    }

    void "a request timeout of #value in #property is rejected"() {
        given:
        ApplicationContext context = startContext((property): value)

        when:
        request(context)

        then:
        NatsClientException e = thrown()
        e.message.contains("is not a positive duration")

        cleanup:
        context.close()

        where:
        property                       | value  | request
        "rpc.short-timeout"            | "soon" | { it.getBean(SlowPublisher).callWithShortTimeout("hello") }
        "rpc.short-timeout"            | "0s"   | { it.getBean(SlowPublisher).callWithShortTimeout("hello") }
        "nats.default.request-timeout" | "-1s"  | { it.getBean(SilentPublisher).call("hello") }
        "nats.default.request-timeout" | "soon" | { it.getBean(SilentPublisher).call("hello") }
    }
}
