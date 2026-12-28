package io.micronaut.nats.rpc

import io.micronaut.context.ApplicationContext
import io.micronaut.nats.AbstractNatsTest
import io.micronaut.nats.exception.NatsClientException
import io.nats.client.Connection
import reactor.core.publisher.Mono

import java.time.Duration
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
        producer.rpcCallAsCompletable("hello")

        // no rpc calls
        Mono.from(producer.noRpcCall("hello")).block() == null
        producer.noRpcCallMono("hello").block() == null

        cleanup:
        context.close()
    }

    void "a request without a reply fails after the timeout of #source"() {
        given:
        ApplicationContext context = startContext("nats.default.request-timeout": "300ms", "rpc.short-timeout": "300ms")
        context.getBean(Connection).subscribe("rpc.silent")
        long start = System.nanoTime()

        when:
        request(context)

        then:
        Exception e = thrown()
        e.cause instanceof TimeoutException
        Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(3)

        cleanup:
        context.close()

        where:
        source                     | request
        "the connection"           | { it.getBean(SilentPublisher).call("hello") }
        "the method, not the type" | { it.getBean(SlowPublisher).callWithShortTimeout("hello") }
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
