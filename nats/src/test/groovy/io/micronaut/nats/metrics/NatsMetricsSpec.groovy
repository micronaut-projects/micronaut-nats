package io.micronaut.nats.metrics

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Meter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import io.micrometer.core.instrument.binder.MeterBinder
import io.micrometer.core.instrument.config.MeterFilter
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.aop.Around
import io.micronaut.aop.InterceptorBean
import io.micronaut.aop.MethodInterceptor
import io.micronaut.aop.MethodInvocationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.messaging.annotation.MessageBody
import io.micronaut.nats.annotation.NatsClient
import io.micronaut.nats.annotation.NatsListener
import io.micronaut.nats.annotation.Subject
import io.micronaut.nats.exception.NatsClientException
import io.micronaut.nats.exception.NatsNoRespondersException
import io.micronaut.nats.jetstream.AbstractJetstreamTest
import io.micronaut.nats.jetstream.JetStreamConsumerRegistry
import io.micronaut.nats.jetstream.annotation.JetStreamClient
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.micronaut.nats.jetstream.annotation.JetStreamListener
import io.micronaut.nats.jetstream.annotation.KeyValueListener
import io.micronaut.nats.jetstream.annotation.ObjectStoreListener
import io.micronaut.nats.jetstream.annotation.PushConsumer
import io.micronaut.nats.service.NatsServiceErrorException
import io.micronaut.nats.service.NatsServiceException
import io.micronaut.nats.service.annotation.NatsEndpoint
import io.micronaut.nats.service.annotation.NatsService
import io.micronaut.nats.service.annotation.NatsServiceClient
import io.nats.client.Connection
import io.nats.client.JetStreamManagement
import io.nats.client.KeyValue
import io.nats.client.Nats
import io.nats.client.Subscription
import io.nats.client.api.AckPolicy
import io.nats.client.api.ConsumerConfiguration
import io.nats.client.api.ObjectInfo
import io.nats.client.api.PublishAck
import io.nats.client.api.StorageType
import io.nats.client.api.StreamConfiguration
import jakarta.inject.Singleton
import reactor.core.Disposable
import reactor.core.publisher.Mono
import spock.util.concurrent.PollingConditions

import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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

    void "the meters of a failed registration are replaced with those of the next connection"() {
        given:
        ApplicationContext context = startContext("failing-connection-meter": true)
        MeterRegistry registry = context.getBean(MeterRegistry)
        Connection first = context.getBean(Connection)

        expect: "the registration stopped partway"
        registry.find("nats.connection.bytes").functionCounter() != null
        registry.find("nats.connection.reconnects").functionCounter() == null

        when:
        context.destroyBean(first)
        Connection second = context.getBean(Connection)
        100.times { second.publish("metrics.traffic", "abc".bytes) }

        then:
        registry.find("nats.connection.reconnects").functionCounter() != null
        conditions.eventually {
            assert traffic(registry, "messages", "out") >= 100
            assert traffic(registry, "bytes", "out") >= 300
        }

        cleanup:
        context.close()
    }

    void "listener methods are timed with their outcome"() {
        given:
        ApplicationContext context = startContext("listeners": "core")
        Connection connection = context.getBean(Connection)
        MeterRegistry registry = context.getBean(MeterRegistry)

        when: "a message is processed, one fails in the method and one cannot be bound"
        [quantity(1), quantity(0), "one".bytes].each { connection.publish("metrics.core.orders", it) }

        then:
        conditions.eventually {
            assert coreTimer(registry, "success", "none")?.count() == 1
            assert coreTimer(registry, "failure", "IllegalStateException")?.count() == 1
            assert coreTimer(registry, "failure", "SerializationException")?.count() == 1
        }

        cleanup:
        context.close()
    }

    void "JetStream listener methods are timed until their stage completes"() {
        given:
        ApplicationContext context = startContext(
                "listeners": "jetstream",
                "nats.default.jetstream.streams.widgets.consumers.metrics.filter-subject": "subject.metrics")
        Connection connection = context.getBean(Connection)
        MeterRegistry registry = context.getBean(MeterRegistry)
        JetStreamManagement jsm = context.getBean(JetStreamManagement)

        when:
        connection.jetStream().publish("subject.metrics", "one".bytes)
        connection.jetStream().publish("subject.push", "one".bytes)

        then:
        conditions.eventually {
            Timer timer = registry.find("nats.jetstream.listener.duration")
                    .tags("connection", "default", "stream", "widgets", "consumer", "metrics",
                            "listener", "StageListener.receive", "result", "success", "exception", "none")
                    .timer()
            assert timer?.count() == 1
            assert timer.totalTime(TimeUnit.MILLISECONDS) >= 500
            assert registry.find("nats.jetstream.listener.duration")
                    .tags("connection", "default", "stream", "widgets", "consumer", "metricsPush",
                            "listener", "StageListener.push", "result", "success", "exception", "none")
                    .timer()?.count() == 1
            assert jsm.getConsumerInfo("widgets", "metrics").numAckPending == 0
        }

        cleanup:
        context.close()
    }

    void "failing meters do not affect the messages"() {
        given:
        ApplicationContext context = startContext(
                "listeners": "jetstream",
                "failing-meters": true,
                "nats.default.jetstream.streams.widgets.consumers.metrics.filter-subject": "subject.metrics")
        Connection connection = context.getBean(Connection)
        StageListener listener = context.getBean(StageListener)
        JetStreamManagement jsm = context.getBean(JetStreamManagement)

        when:
        connection.jetStream().publish("subject.metrics", "one".bytes)
        connection.jetStream().publish("subject.metrics", "two".bytes)

        then:
        conditions.eventually {
            assert listener.received == ["one", "two"]
            assert jsm.getConsumerInfo("widgets", "metrics").delivered.consumerSequence == 2
            assert jsm.getConsumerInfo("widgets", "metrics").numAckPending == 0
        }
        !context.getBean(MeterRegistry).meters.any { it.id.name == "nats.jetstream.listener.duration" }

        cleanup:
        context.close()
    }

    void "the entries of the bucket listener methods are timed with their outcome"() {
        given:
        ApplicationContext context = startContext("listeners": "buckets")
        MeterRegistry registry = context.getBean(MeterRegistry)
        KeyValue keyValue = context.getBean(Connection).keyValue("examplebucket")

        when: "an entry is processed, one fails after its stage and a delete is not passed to the method"
        keyValue.put("timed", "one")
        keyValue.put("timed", "fail")
        keyValue.delete("timed")
        context.getBean(Connection).objectStore("examplestore").put("timed", "one".bytes)

        then:
        conditions.eventually {
            assert bucketTimer(registry, "keyvalue", "examplebucket", "onValue", "success", "none")?.count() == 1
            assert bucketTimer(registry, "keyvalue", "examplebucket", "onValue", "failure",
                    "IllegalStateException")?.count() == 1
            assert bucketTimer(registry, "objectstore", "examplestore", "onObject", "success", "none")?.count() == 1
        }
        registry.find("nats.jetstream.keyvalue.listener.duration").timers()*.count().sum() == 2

        cleanup:
        context.close()
    }

    void "each publish of a JetStream client is timed until its outcome"() {
        given:
        ApplicationContext context = startContext()
        MetricsClient client = context.getBean(MetricsClient)
        MeterRegistry registry = context.getBean(MeterRegistry)
        Subscription silent = context.getBean(Connection).subscribe("metrics.silent")

        when:
        client.blocking("one".bytes)
        client.future("two".bytes).get(5, TimeUnit.SECONDS)
        client.reactive("three".bytes).block(Duration.ofSeconds(5))
        Disposable unanswered = client.unanswered("four".bytes).subscribe()
        assert silent.nextMessage(Duration.ofSeconds(5)) != null
        unanswered.dispose()

        then:
        conditions.eventually {
            assert publishTimer(registry, "blocking", "success", "none")?.count() == 1
            assert publishTimer(registry, "future", "success", "none")?.count() == 1
            assert publishTimer(registry, "reactive", "success", "none")?.count() == 1
            assert publishTimer(registry, "unanswered", "failure", "CancellationException")?.count() == 1
        }

        when:
        client.unbound("five".bytes)

        then:
        thrown(NatsClientException)
        publishTimer(registry, "unbound", "failure", "IOException").count() == 1

        cleanup:
        context.close()
    }

    void "each publish and request of a NATS client is timed with its outcome"() {
        given:
        ApplicationContext context = startContext()
        CoreClient client = context.getBean(CoreClient)
        MeterRegistry registry = context.getBean(MeterRegistry)
        Connection connection = context.getBean(Connection)
        connection.createDispatcher({ message -> connection.publish(message.replyTo, message.data) })
                .subscribe("metrics.echo")

        when:
        client.publish("one".bytes)
        String reply = client.request("two")

        then:
        reply == "two"
        clientTimer(registry, "nats.producer.duration", "publish", "success", "none").count() == 1
        clientTimer(registry, "nats.producer.request.duration", "request", "success", "none").count() == 1

        when:
        client.unanswered("three")

        then:
        thrown(NatsNoRespondersException)
        clientTimer(registry, "nats.producer.request.duration", "unanswered", "failure", "NatsNoRespondersException")
                .count() == 1

        cleanup:
        context.close()
    }

    void "the requests of a service and of its client are timed with their outcome"() {
        given:
        ApplicationContext context = startContext("listeners": "service")
        Connection connection = context.getBean(Connection)
        MetricsServiceClient client = context.getBean(MetricsServiceClient)
        MeterRegistry registry = context.getBean(MeterRegistry)

        expect:
        client.take(1) == 1

        when:
        client.take(-1)

        then:
        thrown(NatsServiceErrorException)

        when:
        client.take(0)

        then:
        thrown(NatsServiceErrorException)
        connection.request("metrics.service.take", "one".bytes, Duration.ofSeconds(5)) != null

        when:
        client.absent(1)

        then:
        thrown(NatsNoRespondersException)
        conditions.eventually {
            assert serviceTimer(registry, "nats.service.duration", "take", "success", "none")?.count() == 1
            assert serviceTimer(registry, "nats.service.duration", "take", "failure",
                    "NatsServiceException")?.count() == 1
            assert serviceTimer(registry, "nats.service.duration", "take", "failure",
                    "IllegalStateException")?.count() == 1
            assert serviceTimer(registry, "nats.service.duration", "take", "failure",
                    "SerializationException")?.count() == 1
            assert serviceTimer(registry, "nats.service.client.duration", "take", "success", "none")?.count() == 1
            assert serviceTimer(registry, "nats.service.client.duration", "take", "failure",
                    "NatsServiceErrorException")?.count() == 2
            assert serviceTimer(registry, "nats.service.client.duration", "absent", "failure",
                    "NatsNoRespondersException")?.count() == 1
        }
        registry.find("nats.listener.duration").timers().empty

        cleanup:
        context.close()
    }

    void "the pending messages of the durable consumers are gauged"() {
        given:
        Connection setup = Nats.connect("nats://localhost:${natsContainer.getMappedPort(4222)}")
        setup.jetStreamManagement().addStream(StreamConfiguration.builder()
                .name("external").subjects("external.>").storageType(StorageType.Memory).build())
        setup.jetStreamManagement().addOrUpdateConsumer("external",
                ConsumerConfiguration.builder().durable("listened").build())
        ApplicationContext context = startContext(
                "listeners": "external",
                "micronaut.metrics.binders.nats.consumer-info-interval": "200ms",
                "nats.default.jetstream.streams.widgets.consumers.waiting.filter-subject": "subject.waiting",
                "nats.default.jetstream.streams.widgets.consumers.audit.ordered": true)
        MeterRegistry registry = context.getBean(MeterRegistry)
        JetStreamManagement jsm = context.getBean(JetStreamManagement)

        when:
        ["one", "two", "three"].each { setup.jetStream().publish("subject.waiting", it.bytes) }

        then:
        conditions.eventually {
            assert consumerGauge(registry, "pending", "widgets", "waiting").value() == 3
            assert consumerGauge(registry, "ack.pending", "widgets", "waiting").value() == 0
            assert consumerGauge(registry, "pending", "external", "listened").value() == 0
        }
        registry.find("nats.jetstream.consumer.pending").tag("consumer", "audit").gauge() == null

        when:
        assert context.getBean(JetStreamConsumerRegistry).getConsumerContext("waiting").next() != null

        then:
        conditions.eventually {
            assert consumerGauge(registry, "pending", "widgets", "waiting").value() == 2
            assert consumerGauge(registry, "ack.pending", "widgets", "waiting").value() == 1
        }

        when:
        jsm.deleteConsumer("widgets", "waiting")

        then:
        conditions.eventually {
            assert Double.isNaN(consumerGauge(registry, "pending", "widgets", "waiting").value())
            assert Double.isNaN(consumerGauge(registry, "ack.pending", "widgets", "waiting").value())
        }

        cleanup:
        context?.close()
        setup?.close()
    }

    void "the consumer gauges open no connection and follow the next one"() {
        given:
        ApplicationContext context = startContext(
                "micronaut.metrics.binders.nats.consumer-info-interval": "100ms",
                "nats.default.jetstream.streams.widgets.consumers.waiting.filter-subject": "subject.waiting")
        MeterRegistry registry = context.getBean(MeterRegistry)
        Gauge pending = consumerGauge(registry, "pending", "widgets", "waiting")
        conditions.eventually {
            assert pending.value() == 0
        }

        when:
        context.destroyBean(context.getBean(Connection))

        then:
        conditions.eventually {
            assert Double.isNaN(pending.value())
        }
        context.getActiveBeanRegistrations(Connection).empty

        when:
        context.getBean(Connection).jetStream().publish("subject.waiting", "one".bytes)

        then:
        conditions.eventually {
            assert pending.value() == 1
        }

        cleanup:
        context.close()
    }

    void "an interval of zero disables the consumer gauges only"() {
        given:
        ApplicationContext context = startContext(
                "micronaut.metrics.binders.nats.consumer-info-interval": "0s",
                "nats.default.jetstream.streams.widgets.consumers.waiting.filter-subject": "subject.waiting")
        MeterRegistry registry = context.getBean(MeterRegistry)

        expect:
        registry.find("nats.jetstream.consumer.pending").gauge() == null
        registry.find("nats.connection.reconnects").functionCounter() != null

        cleanup:
        context.close()
    }

    private static Gauge consumerGauge(MeterRegistry registry, String gauge, String stream, String consumer) {
        return registry.get("nats.jetstream.consumer." + gauge)
                .tags("connection", "default", "stream", stream, "consumer", consumer)
                .gauge()
    }

    private static Timer publishTimer(MeterRegistry registry, String method, String result, String exception) {
        return registry.find("nats.jetstream.producer.duration")
                .tags("connection", "default", "client", "MetricsClient." + method,
                        "result", result, "exception", exception)
                .timer()
    }

    private static Timer bucketTimer(MeterRegistry registry, String store, String bucket, String method,
                                     String result, String exception) {
        return registry.find("nats.jetstream." + store + ".listener.duration")
                .tags("connection", "default", "bucket", bucket, "listener", "BucketListener." + method,
                        "result", result, "exception", exception)
                .timer()
    }

    private static Timer clientTimer(MeterRegistry registry, String timer, String method, String result,
                                     String exception) {
        return registry.find(timer)
                .tags("connection", "default", "client", "CoreClient." + method,
                        "result", result, "exception", exception)
                .timer()
    }

    private static Timer serviceTimer(MeterRegistry registry, String name, String endpoint, String result,
                                      String exception) {
        return registry.find(name)
                .tags("connection", "default", "service", "Metrics", "endpoint", endpoint,
                        "result", result, "exception", exception)
                .timer()
    }

    private static byte[] quantity(int value) {
        return ByteBuffer.allocate(4).putInt(value).array()
    }

    private static Timer coreTimer(MeterRegistry registry, String result, String exception) {
        return registry.find("nats.listener.duration")
                .tags("connection", "default", "subject", "metrics.core.*", "listener", "CoreListener.receive",
                        "result", result, "exception", exception)
                .timer()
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

        @Singleton
        @Requires(property = "failing-meters", value = "true")
        MeterFilter failingListenerMeters() {
            return new MeterFilter() {
                @Override
                Meter.Id map(Meter.Id id) {
                    if (id.name.endsWith("listener.duration")) {
                        throw new IllegalStateException("broken meter")
                    }
                    return id
                }
            }
        }

        @Singleton
        @Requires(property = "failing-connection-meter", value = "true")
        MeterFilter failingOnceConnectionMeter() {
            AtomicBoolean failed = new AtomicBoolean()
            return new MeterFilter() {
                @Override
                Meter.Id map(Meter.Id id) {
                    if (id.name == "nats.connection.reconnects" && failed.compareAndSet(false, true)) {
                        throw new IllegalStateException("broken meter")
                    }
                    return id
                }
            }
        }
    }

    @Singleton
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    @Requires(property = "listeners", value = "buckets")
    static class BucketListener {

        @KeyValueListener("examplebucket")
        CompletionStage<Void> onValue(String value) {
            return value == "fail"
                    ? CompletableFuture.failedFuture(new IllegalStateException("failed stage"))
                    : CompletableFuture.completedFuture(null)
        }

        @ObjectStoreListener("examplestore")
        void onObject(ObjectInfo info) {
        }
    }

    @JetStreamListener
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    @Requires(property = "listeners", value = "external")
    static class ExternalListener {

        @JetStreamConsumer(value = "listened", stream = "external")
        void receive(byte[] data) {
        }
    }

    @JetStreamClient
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    static interface MetricsClient {

        @Subject("subject.published")
        PublishAck blocking(@MessageBody byte[] data)

        @Subject("subject.published")
        CompletableFuture<PublishAck> future(@MessageBody byte[] data)

        @Subject("subject.published")
        Mono<PublishAck> reactive(@MessageBody byte[] data)

        @Subject("metrics.silent")
        Mono<PublishAck> unanswered(@MessageBody byte[] data)

        @Subject("metrics.unbound")
        PublishAck unbound(@MessageBody byte[] data)
    }

    @NatsClient
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    static interface CoreClient {

        @Subject("metrics.published")
        void publish(byte[] data)

        @Subject("metrics.echo")
        String request(String data)

        @Subject("metrics.nobody")
        String unanswered(String data)
    }

    @NatsService(name = "Metrics", version = "1.0.0")
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    @Requires(property = "listeners", value = "service")
    static class MetricsService {

        @NatsEndpoint(subject = "metrics.service.take")
        int take(int quantity) {
            if (quantity < 0) {
                throw new NatsServiceException(400, "negative")
            }
            if (quantity == 0) {
                throw new IllegalStateException("none left")
            }
            return quantity
        }
    }

    @NatsServiceClient("Metrics")
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    static interface MetricsServiceClient {

        @NatsEndpoint(subject = "metrics.service.take")
        int take(int quantity)

        @NatsEndpoint(subject = "metrics.service.absent")
        int absent(int quantity)
    }

    @Around
    @Retention(RetentionPolicy.RUNTIME)
    static @interface Proxied {
    }

    @Singleton
    @InterceptorBean(Proxied)
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    static class ProxiedInterceptor implements MethodInterceptor<Object, Object> {

        @Override
        Object intercept(MethodInvocationContext<Object, Object> context) {
            return context.proceed()
        }
    }

    @Proxied
    @NatsListener
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    @Requires(property = "listeners", value = "core")
    static class CoreListener {

        @Subject("metrics.core.*")
        void receive(int quantity) {
            if (quantity == 0) {
                throw new IllegalStateException("none left")
            }
        }
    }

    @JetStreamListener
    @Requires(property = "spec.name", value = "NatsMetricsSpec")
    @Requires(property = "listeners", value = "jetstream")
    static class StageListener {

        final List<String> received = new CopyOnWriteArrayList<>()

        @JetStreamConsumer("metrics")
        CompletionStage<Void> receive(byte[] data) {
            received.add(new String(data))
            return CompletableFuture.runAsync({ }, CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS))
        }

        @PushConsumer(value = "widgets", subject = "subject.push", durable = "metricsPush", ackPolicy = AckPolicy.All)
        void push(byte[] data) {
        }
    }
}
