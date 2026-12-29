package io.micronaut.nats.rpc

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.context.event.BeanCreatedEvent
import io.micronaut.context.event.BeanCreatedEventListener
import io.micronaut.core.serialize.exceptions.SerializationException
import io.micronaut.nats.AbstractNatsTest
import io.micronaut.nats.ConsumerRegistry
import io.micronaut.nats.annotation.NatsListener
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.exception.NatsClientException
import io.micronaut.nats.exception.NatsConnectionClosingException
import io.micronaut.nats.exception.NatsNoRespondersException
import io.micronaut.nats.exception.NatsRequestException
import io.micronaut.nats.exception.NatsRequestTimeoutException
import io.micronaut.runtime.graceful.GracefulShutdownCapable
import io.micronaut.scheduling.TaskExecutors
import io.nats.client.Connection
import io.nats.client.JetStreamStatusException
import io.nats.client.MessageHandler
import io.nats.client.Nats
import io.nats.client.Subscription
import jakarta.inject.Singleton
import reactor.core.publisher.Mono
import spock.util.concurrent.PollingConditions

import java.time.Duration
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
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

    void "a graceful shutdown processes the buffered messages of all listeners and replies to the buffered requests"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "slow",
                "micronaut.lifecycle.graceful-shutdown.enabled": true)
        SlowListener listener = context.getBean(SlowListener)
        Connection connection = context.getBean(Connection)
        Connection client = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")
        List<String> subjects = (1..5).collect { "rpc.slow$it".toString() }
        connection.flush(Duration.ofSeconds(5))

        when:
        subjects.each { subject -> (1..3).each { client.publish(subject, "$it".toString().bytes) } }
        def replies = subjects.collect { client.request(it, "last".bytes) }

        then:
        new PollingConditions(timeout: 10).eventually { assert connection.statistics.inMsgs == 20 }
        listener.received.empty

        when:
        long started = System.nanoTime()
        context.close()
        Duration shutdown = Duration.ofNanos(System.nanoTime() - started)

        then:
        subjects.every { subject ->
            listener.received.findAll { it.startsWith(subject + ":") } == ["1", "2", "3", "last"].collect { "$subject:$it".toString() }
        }
        replies.every { new String(it.get(5, TimeUnit.SECONDS).data) == "LAST" }
        connection.statistics.reconnects == 0
        shutdown < Duration.ofSeconds(10)

        cleanup:
        client.close()
    }

    void "a graceful shutdown waits for a request which the executor has not passed to the method yet, next to another handler"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "delayed",
                "nats.default.use-dispatcher-with-executor": true,
                "micronaut.lifecycle.graceful-shutdown.enabled": true)
        DelayingExecutorListener executors = context.getBean(DelayingExecutorListener)
        CountDownLatch otherHandler = new CountDownLatch(1)
        context.getBean(ConsumerRegistry).getConsumerSubscription("delayed-listener").first()
                .dispatcher.subscribe("rpc.other", { otherHandler.countDown() } as MessageHandler)
        context.getBean(Connection).flush(Duration.ofSeconds(5))
        Connection client = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")

        when:
        def reply = client.request("rpc.delayed", "last".bytes)

        then:
        executors.held.await(10, TimeUnit.SECONDS)

        when:
        client.publish("rpc.other", "other".bytes)

        then:
        otherHandler.await(10, TimeUnit.SECONDS)

        when:
        long started = System.nanoTime()
        context.close()
        Duration shutdown = Duration.ofNanos(System.nanoTime() - started)

        then:
        new String(reply.get(5, TimeUnit.SECONDS).data) == "LAST"
        shutdown < Duration.ofSeconds(10)

        cleanup:
        executors.release.countDown()
        client.close()
    }

    void "a method which exceeds the grace period does not hold up the shutdown"() {
        given:
        ApplicationContext context = startContext(
                "consumer": "blocking",
                "micronaut.lifecycle.graceful-shutdown.enabled": true,
                "micronaut.lifecycle.graceful-shutdown.grace-period": "1s")
        BlockingListener listener = context.getBean(BlockingListener)
        context.getBean(Connection).flush(Duration.ofSeconds(5))
        Connection client = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")

        when:
        ["one", "two"].each { client.publish("rpc.blocking", it.bytes) }

        then:
        new PollingConditions(timeout: 10).eventually { assert listener.received == ["one"] }

        when:
        long started = System.nanoTime()
        context.close()
        Duration shutdown = Duration.ofNanos(System.nanoTime() - started)

        then:
        shutdown < Duration.ofSeconds(5)
        listener.received == ["one"]

        cleanup:
        listener.release.countDown()
        client.close()
    }

    void "closing the context flushes the connection"() {
        given:
        ApplicationContext context = startContext()
        Connection connection = context.getBean(Connection)
        long flushes = connection.statistics.flushCounter

        when:
        context.close()

        then:
        connection.statistics.flushCounter > flushes
    }

    @Requires(property = "spec.name", value = "RpcSpec")
    @Requires(property = "consumer", value = "slow")
    @NatsListener
    static class SlowListener implements GracefulShutdownCapable {

        final List<String> received = new CopyOnWriteArrayList<>()

        final CountDownLatch shutdownStarted = new CountDownLatch(1)

        @Override
        CompletionStage<?> shutdownGracefully() {
            shutdownStarted.countDown()
            return CompletableFuture.completedFuture(null)
        }

        @Subject("rpc.slow1")
        String receive1(String data) {
            return receive("rpc.slow1", data)
        }

        @Subject("rpc.slow2")
        String receive2(String data) {
            return receive("rpc.slow2", data)
        }

        @Subject("rpc.slow3")
        String receive3(String data) {
            return receive("rpc.slow3", data)
        }

        @Subject("rpc.slow4")
        String receive4(String data) {
            return receive("rpc.slow4", data)
        }

        @Subject("rpc.slow5")
        String receive5(String data) {
            return receive("rpc.slow5", data)
        }

        private String receive(String subject, String data) {
            shutdownStarted.await(30, TimeUnit.SECONDS)
            sleep 100
            received << "$subject:$data".toString()
            return data.toUpperCase()
        }
    }

    @Requires(property = "spec.name", value = "RpcSpec")
    @Requires(property = "consumer", value = "delayed")
    @NatsListener(clientId = "delayed-listener")
    static class DelayedListener {

        @Subject("rpc.delayed")
        String receive(String data) {
            return data.toUpperCase()
        }
    }

    @Requires(property = "spec.name", value = "RpcSpec")
    @Requires(property = "consumer", value = "delayed")
    @Singleton
    static class DelayingExecutorListener implements BeanCreatedEventListener<ExecutorService>, GracefulShutdownCapable {

        final CountDownLatch held = new CountDownLatch(1)

        final CountDownLatch release = new CountDownLatch(1)

        @Override
        ExecutorService onCreated(BeanCreatedEvent<ExecutorService> event) {
            return event.beanIdentifier.name == TaskExecutors.MESSAGE_CONSUMER
                    ? new DelayingExecutor(event.bean, held, release)
                    : event.bean
        }

        @Override
        CompletionStage<?> shutdownGracefully() {
            CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute { release.countDown() }
            return CompletableFuture.completedFuture(null)
        }
    }

    static class DelayingExecutor extends AbstractExecutorService {

        @Delegate(interfaces = false, includes = ["shutdown", "shutdownNow", "isShutdown", "isTerminated", "awaitTermination"])
        private final ExecutorService delegate
        private final CountDownLatch held
        private final CountDownLatch release

        DelayingExecutor(ExecutorService delegate, CountDownLatch held, CountDownLatch release) {
            this.delegate = delegate
            this.held = held
            this.release = release
        }

        @Override
        void execute(Runnable task) {
            if (task instanceof Future || held.count == 0) {
                delegate.execute(task)
                return
            }
            delegate.execute {
                held.countDown()
                release.await(30, TimeUnit.SECONDS)
                task.run()
            }
        }
    }

    @Requires(property = "spec.name", value = "RpcSpec")
    @Requires(property = "consumer", value = "blocking")
    @NatsListener
    static class BlockingListener {

        final List<String> received = new CopyOnWriteArrayList<>()

        final CountDownLatch release = new CountDownLatch(1)

        @Subject("rpc.blocking")
        void receive(String data) {
            received << data
            release.await(30, TimeUnit.SECONDS)
        }
    }
}
