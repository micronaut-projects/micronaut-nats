package io.micronaut.nats.jetstream

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.context.event.ApplicationEventListener
import io.micronaut.context.event.ShutdownEvent
import io.micronaut.core.order.Ordered
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.messaging.annotation.MessageBody
import io.micronaut.nats.annotation.NatsConnection
import io.micronaut.nats.jetstream.annotation.Key
import io.micronaut.nats.jetstream.annotation.KeyValueListener
import io.micronaut.nats.jetstream.annotation.KeyValueStore
import io.micronaut.nats.jetstream.annotation.Revision
import io.micronaut.nats.jetstream.exception.KeyValueListenerException
import io.micronaut.nats.jetstream.exception.KeyValueListenerExceptionHandler
import io.micronaut.runtime.graceful.GracefulShutdownManager
import io.nats.client.JetStreamApiException
import io.nats.client.JetStreamManagement
import io.nats.client.KeyValue
import io.nats.client.KeyValueManagement
import io.nats.client.Message
import io.nats.client.api.KeyValueConfiguration
import io.nats.client.api.KeyValueEntry
import io.nats.client.api.KeyValueOperation
import io.nats.client.api.KeyValueStatus
import io.nats.client.api.KeyValueWatchOption
import jakarta.inject.Inject
import jakarta.inject.Singleton
import org.jspecify.annotations.Nullable
import reactor.core.publisher.Mono
import reactor.core.publisher.Sinks
import spock.lang.Unroll
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class KeyValueSpec extends AbstractJetstreamTest {

    private static final String BYTE_KEY = "byteKey";
    private static final String STRING_KEY = "stringKey";
    private static final String LONG_KEY = "longKey";
    private static final String NOT_FOUND = "notFound";

    void "simple factory test"() {
        given:
        ApplicationContext applicationContext = startContext()
        KeyValueManagement kvm = applicationContext.getBean(KeyValueManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))

        when:
        KeyValueStatus kvs = kvm.getStatus("examplebucket")

        then:
        kvm != null
        kvs != null

        when:
        KeyValueConfiguration kvc = KeyValueConfiguration.builder(kvs.getConfiguration())
                .description("Some new description")
                .maxHistoryPerKey(6)
                .build()
        kvs = kvm.update(kvc)

        then:
        kvs.description == "Some new description"
        kvs.maxHistoryPerKey == 6

        when:
        kvm.delete("examplebucket")
        kvm.getStatus("examplebucket")

        then:
        thrown JetStreamApiException

        cleanup:
        applicationContext.close()
    }

    void "no creation or update of kv store"() {
        when:
        ApplicationContext applicationContext = startContext(["nats.default.jetstream.keyvalue.examplebucket.createOrUpdate": "false" ])
        KeyValueManagement kvm = applicationContext.getBean(KeyValueManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))

        then:
        !kvm.getBucketNames().contains("examplebucket")

        cleanup:
        applicationContext.close()
    }

    void "full test"() {
        given:
        ApplicationContext applicationContext = startContext()
        KeyValueManagement kvm = applicationContext.getBean(KeyValueManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))
        KeyValue kv = applicationContext.getBean(KeyValueHolder).keyValueBucket

        when:
        kv.put(BYTE_KEY, "Byte Value 1".getBytes())
        kv.put(STRING_KEY, "String Value 1")
        def seq = kv.put(LONG_KEY, 1)

        then:
        seq == 3
        kv.get(BYTE_KEY).getValue() == "Byte Value 1".getBytes()
        kv.get(STRING_KEY).getValueAsString() == "String Value 1"
        kv.get(LONG_KEY).getValueAsLong() == 1

        when:
        kv.delete(BYTE_KEY)

        then:
        kv.get(BYTE_KEY) == null

        when:
        KeyValueEntry kve = kv.get(NOT_FOUND)

        then:
        kve == null

        when:
        kv.put(BYTE_KEY, "Byte Value 2".getBytes())
        kv.put(STRING_KEY, "String Value 2")
        seq = kv.put(LONG_KEY, 2)

        then:
        seq == 7
        kv.get(BYTE_KEY).getValue() == "Byte Value 2".getBytes()
        kv.get(STRING_KEY).getValueAsString() == "String Value 2"
        kv.get(LONG_KEY).getValueAsLong() == 2

        cleanup:
        applicationContext.close()
    }

    void "mutliple injects via injection point"() {
        given:
        ApplicationContext applicationContext = startContext()
        KeyValueManagement kvm = applicationContext.getBean(KeyValueManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))

        when:
        def keyValueHolder = applicationContext.getBean(KeyValueHolder)

        then:
        keyValueHolder.keyValueBucket != null
        keyValueHolder.exampleBucket2 != null

        when:
        keyValueHolder.keyValueBucket.put("testKey1", "testValue1")
        keyValueHolder.exampleBucket2.put("testKey2", "testValue2")

        then:
        keyValueHolder.keyValueBucket.get("testKey1").getValueAsString() == "testValue1"
        keyValueHolder.exampleBucket2.get("testKey2").getValueAsString() == "testValue2"

        cleanup:
        applicationContext.close()
    }

    void "mirroring key value"() {
        given:
        ApplicationContext context = startContext([
                "nats.default.jetstream.keyvalue.m-examplebucket.storage-type": "Memory",
                "nats.default.jetstream.keyvalue.m-examplebucket.mirror.name": "examplebucket",
        ])
        KeyValueManagement kvm = context.getBean(KeyValueManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))
        JetStreamManagement jsm = context.getBean(JetStreamManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))
        KeyValueMirrorHolder kvHolder = context.getBean(KeyValueMirrorHolder)
        PollingConditions conditions = new PollingConditions(timeout: 5)

        when:
        kvHolder.keyValueBucket.put("hello", "world")

        then: "the entry is mirrored into the stream backing the mirror bucket"
        kvHolder.mirror != null
        conditions.eventually {
            new String(jsm.getLastMessage("KV_m-examplebucket", '$KV.examplebucket.hello').data) == "world"
        }

        cleanup:
        kvm.delete("examplebucket")
        kvm.delete("m-examplebucket")
        context.close()
    }


    void "listeners receive the latest values, then updates and deletes"() {
        given:
        ApplicationContext writer = startContext()
        writer.getBean(KeyValueHolder).keyValueBucket.put("app.color", "red")
        writer.close()

        when:
        ApplicationContext context = startContext([listener: "replay", "kv.bucket": "examplebucket"])
        KeyValue kv = context.getBean(KeyValueHolder).keyValueBucket
        ReplayListener listener = context.getBean(ReplayListener)
        kv.put("app.color", "blue")
        kv.put("other.color", "black")
        kv.delete("app.color")
        kv.put("app.color", "green")

        then:
        new PollingConditions(timeout: 5).eventually {
            listener.values == [["red", "app.color", 1L], ["blue", "app.color", 2L], ["green", "app.color", 5L]]
            listener.changes == [["red", KeyValueOperation.PUT, 1L],
                                 ["blue", KeyValueOperation.PUT, 2L],
                                 [null, KeyValueOperation.DELETE, 4L],
                                 ["green", KeyValueOperation.PUT, 5L]]
        }
        context.getBean(KeyValueListenerRegistry).buckets == ["examplebucket"] as Set
        context.getBean(KeyValueListenerRegistry).getSubscriptions("examplebucket").size() == 2

        cleanup:
        context.close()
    }

    void "a listener handles its own failures and finishes an entry before the next"() {
        given:
        ApplicationContext context = startContext([listener: "failing"])
        KeyValue kv = context.getBean(KeyValueHolder).keyValueBucket
        FailingListener listener = context.getBean(FailingListener)

        when:
        kv.put("a", "fail")
        kv.put("b", "")
        kv.put("c", "slow")
        kv.put("d", "next")

        then:
        new PollingConditions(timeout: 5).eventually {
            listener.events == ["slow started", "slow finished", "next"]
            listener.errors == [["a", "failed stage"],
                                ["b", "The value of the key 'b' is empty, but the parameter 'value' is not nullable"]]
        }

        cleanup:
        context.close()
    }

    void "a graceful shutdown finishes the running Mono entry and skips the buffered ones"() {
        given:
        ApplicationContext context = startContext([listener: "shutdown"])
        KeyValue kv = context.getBean(KeyValueHolder).keyValueBucket
        ShutdownListener listener = context.getBean(ShutdownListener)

        when:
        ["a", "b", "c"].each { kv.put(it, it) }

        then:
        new PollingConditions(timeout: 5).eventually {
            listener.events == ["a started"]
        }

        when: "the other entries reached the client before the shutdown begins"
        sleep 500
        def shutdown = context.getBean(GracefulShutdownManager).shutdownGracefully().toCompletableFuture()
        sleep 500

        then:
        !shutdown.done

        when:
        listener.release.tryEmitEmpty()
        shutdown.get(5, TimeUnit.SECONDS)

        then:
        listener.events == ["a started", "a finished"]
        listener.errors.empty

        cleanup:
        context.close()
    }

    void "closing the context stops the watches before the listeners are destroyed"() {
        given:
        ApplicationContext context = startContext([listener: "blocking"])
        KeyValue kv = context.getBean(KeyValueHolder).keyValueBucket
        BlockingListener listener = context.getBean(BlockingListener)

        when:
        ["a", "b"].each { kv.put(it, it) }

        then:
        new PollingConditions(timeout: 5).eventually {
            listener.values == ["a"]
        }

        when: "the other entry reached the client, and the running one is released during the shutdown"
        sleep 500
        context.close()

        then:
        listener.values == ["a"]
    }

    @Unroll
    void "startup fails for a listener with #problem"() {
        when:
        startContext([listener: problem, "nats.other.addresses": ["nats://localhost:${natsContainer.getMappedPort(4222)}"]])

        then:
        Exception e = thrown()
        e.message.contains(message)

        where:
        problem                 | message
        "no bucket"             | "the bucket is missing"
        "an unknown bucket"     | "Could not watch the bucket 'unknown' on connection 'default'"
        "contradicting options" | "UPDATES_ONLY and INCLUDE_HISTORY cannot be combined"
        "metadata and a value"  | "META_ONLY delivers no values"
        "a message parameter"   | "parameter 'message': a Message cannot be the value of a key"
        "no JetStream"          | "the NATS connection 'other' has no JetStream configuration"
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'replay')
    @Singleton
    static class ReplayListener {
        List<List<Object>> values = new CopyOnWriteArrayList<>()
        List<List<Object>> changes = new CopyOnWriteArrayList<>()

        @KeyValueListener(bucket = '${kv.bucket}', keys = 'app.>')
        void onValue(@MessageBody String value, @Key String key, @Revision long revision) {
            values.add([value, key, revision])
        }

        @KeyValueListener(bucket = 'examplebucket', keys = 'app.>')
        void onChange(@Nullable String value, KeyValueOperation operation, KeyValueEntry entry) {
            changes.add([value, operation, entry.revision])
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'failing')
    @Singleton
    static class FailingListener implements KeyValueListenerExceptionHandler {
        List<String> events = new CopyOnWriteArrayList<>()
        List<List<String>> errors = new CopyOnWriteArrayList<>()

        @KeyValueListener('examplebucket')
        CompletionStage<Void> onValue(String value) {
            if (value == "fail") {
                return CompletableFuture.failedFuture(new IllegalStateException("failed stage"))
            }
            if (value == "slow") {
                events.add("slow started")
                return CompletableFuture.runAsync({ events.add("slow finished") },
                        CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS))
            }
            events.add(value)
            return CompletableFuture.completedFuture(null)
        }

        @Override
        void handle(KeyValueListenerException exception) {
            errors.add([exception.entry.key, exception.cause.message])
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'shutdown')
    @Singleton
    static class ShutdownListener implements KeyValueListenerExceptionHandler {
        List<String> events = new CopyOnWriteArrayList<>()
        List<Throwable> errors = new CopyOnWriteArrayList<>()
        Sinks.Empty<Void> release = Sinks.empty()

        @KeyValueListener('examplebucket')
        Mono<Void> onValue(String value) {
            events.add("$value started".toString())
            release.asMono().doOnSuccess { events.add("$value finished".toString()) }
        }

        @Override
        void handle(KeyValueListenerException exception) {
            errors.add(exception.cause)
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'blocking')
    @Singleton
    static class BlockingListener {
        final List<String> values = new CopyOnWriteArrayList<>()
        final CountDownLatch release = new CountDownLatch(1)

        @KeyValueListener('examplebucket')
        void onValue(String value) {
            values << value
            release.await(30, TimeUnit.SECONDS)
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'blocking')
    @Singleton
    static class ReleaseOnShutdown implements ApplicationEventListener<ShutdownEvent>, Ordered {

        private final BlockingListener listener

        ReleaseOnShutdown(BlockingListener listener) {
            this.listener = listener
        }

        @Override
        void onApplicationEvent(ShutdownEvent event) {
            listener.release.countDown()
            sleep 1000
        }

        @Override
        int getOrder() {
            return Ordered.LOWEST_PRECEDENCE
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'no bucket')
    @Singleton
    static class NoBucketListener {
        @KeyValueListener
        void onValue(String value) {
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'an unknown bucket')
    @Singleton
    static class UnknownBucketListener {
        @KeyValueListener('unknown')
        void onValue(String value) {
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'contradicting options')
    @Singleton
    static class ContradictingOptionsListener {
        @KeyValueListener(bucket = 'examplebucket', options = [KeyValueWatchOption.UPDATES_ONLY, KeyValueWatchOption.INCLUDE_HISTORY])
        void onValue(String value) {
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'metadata and a value')
    @Singleton
    static class MetadataValueListener {
        @KeyValueListener(bucket = 'examplebucket', options = KeyValueWatchOption.META_ONLY)
        void onValue(String value) {
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'a message parameter')
    @Singleton
    static class MessageParameterListener {
        @KeyValueListener('examplebucket')
        void onValue(Message message) {
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'listener', value = 'no JetStream')
    @Singleton
    static class NoJetStreamListener {
        @KeyValueListener(bucket = 'examplebucket', connection = 'other')
        void onValue(String value) {
        }
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Singleton
    static class KeyValueHolder {
        @Inject
        @KeyValueStore('examplebucket')
        KeyValue keyValueBucket

        @Inject
        @KeyValueStore('examplebucket2')
        KeyValue exampleBucket2
    }

    @Requires(property = 'spec.name', value = 'KeyValueSpec')
    @Requires(property = 'nats.default.jetstream.keyvalue.m-examplebucket.mirror.name')
    @Singleton
    static class KeyValueMirrorHolder {
        @Inject
        @KeyValueStore('examplebucket')
        KeyValue keyValueBucket

        @Inject
        @KeyValueStore('m-examplebucket')
        KeyValue mirror
    }
}
