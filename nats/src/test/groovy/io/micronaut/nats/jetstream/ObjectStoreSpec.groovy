package io.micronaut.nats.jetstream

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.nats.annotation.NatsConnection
import io.micronaut.nats.jetstream.annotation.ObjectStore
import io.micronaut.nats.jetstream.annotation.ObjectStoreListener
import io.nats.client.JetStreamApiException
import io.nats.client.ObjectStoreManagement
import io.nats.client.api.ObjectInfo
import io.nats.client.api.ObjectMeta
import io.nats.client.api.ObjectStoreStatus
import jakarta.inject.Inject
import jakarta.inject.Singleton
import spock.lang.Unroll
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CopyOnWriteArrayList

class ObjectStoreSpec extends AbstractJetstreamTest {

    void "simple factory test"() {
        given:
        ApplicationContext applicationContext = startContext()
        ObjectStoreManagement osm = applicationContext.getBean(ObjectStoreManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))

        when:
        ObjectStoreStatus oss = osm.getStatus("examplestore")

        then:
        osm != null
        oss != null

        when:
        osm.delete("examplestore")
        osm.getStatus("examplestore")

        then:
        thrown JetStreamApiException

        cleanup:
        applicationContext.close()
    }

    void "no creation or update of kv store"() {
        when:
        ApplicationContext applicationContext = startContext(["nats.default.jetstream.objectstore.examplestore.create": "false" ])
        ObjectStoreManagement osm = applicationContext.getBean(ObjectStoreManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))

        then:
        !osm.getBucketNames().contains("examplestore")

        cleanup:
        applicationContext.close()
    }

    void "full test"() {
        given:
        ApplicationContext applicationContext = startContext()
        ObjectStoreManagement osm = applicationContext.getBean(ObjectStoreManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))
        io.nats.client.ObjectStore os = applicationContext.getBean(ObjectStoreHolder).objectStore

        when:
        ObjectInfo objectInfo = os.put("my-file", "Byte Value 1".getBytes())
        ObjectInfo objectInfo1 = os.put("my-file-1", new ByteArrayInputStream("Byte Value 2".getBytes()))
        ObjectInfo objectInfo2 = os.put(ObjectMeta.builder("my-object").description("test").build(), new ByteArrayInputStream("Object Value 1".getBytes()))

        then:
        objectInfo != null
        objectInfo1 != null
        objectInfo2 != null

        when:
        os.delete("my-file-1")

        then:
        os.getInfo("my-file-1") == null
        os.getInfo("my-file-1", true) != null

        when:
        ObjectInfo oi = os.getInfo("not-found")

        then:
        oi == null

        cleanup:
        applicationContext.close()
    }

    void "mutliple injects via injection point"() {
        given:
        ApplicationContext applicationContext = startContext()
        ObjectStoreManagement osm = applicationContext.getBean(ObjectStoreManagement, Qualifiers.byName(NatsConnection.DEFAULT_CONNECTION))
        def testValue1 = "Test Value 1".getBytes()
        def testValue2 = "Test Value 2".getBytes()


        when:
        def objectStoreHolder = applicationContext.getBean(ObjectStoreHolder)

        then:
        objectStoreHolder.objectStore != null
        objectStoreHolder.exampleStore2 != null

        when:
        objectStoreHolder.objectStore.put("testKey", testValue1)
        objectStoreHolder.exampleStore2.put("testKey", testValue2)

        then:
        def baos1 = new ByteArrayOutputStream()
        objectStoreHolder.objectStore.get("testKey", baos1)
        testValue1 == baos1.toByteArray()

        def baos2 = new ByteArrayOutputStream()
        objectStoreHolder.exampleStore2.get("testKey", baos2)
        testValue2 == baos2.toByteArray()

        cleanup:
        applicationContext.close()
    }

    void "a listener receives stored and deleted objects"() {
        given:
        ApplicationContext applicationContext = startContext([listener: "objects"])
        io.nats.client.ObjectStore os = applicationContext.getBean(ObjectStoreHolder).objectStore
        ObjectsListener listener = applicationContext.getBean(ObjectsListener)
        PollingConditions conditions = new PollingConditions(timeout: 5)

        when:
        os.put("my-file", "Byte Value 1".getBytes())

        then:
        conditions.eventually {
            listener.objects == [["my-file", false]]
        }

        when:
        os.delete("my-file")

        then:
        conditions.eventually {
            listener.objects == [["my-file", false], ["my-file", true]]
        }
        applicationContext.getBean(ObjectStoreListenerRegistry).buckets == ["examplestore"] as Set

        cleanup:
        applicationContext.close()
    }

    @Unroll
    void "startup fails for a listener with #problem"() {
        when:
        startContext([listener: problem])

        then:
        Exception e = thrown()
        e.message.contains(message)

        where:
        problem              | message
        "an extra parameter" | "it must have exactly one parameter of type ObjectInfo"
        "no bucket"          | "the bucket is missing"
    }

    @Requires(property = 'spec.name', value = 'ObjectStoreSpec')
    @Requires(property = 'listener', value = 'objects')
    @Singleton
    static class ObjectsListener {
        List<List<Object>> objects = new CopyOnWriteArrayList<>()

        @ObjectStoreListener("examplestore")
        void onObject(ObjectInfo info) {
            objects.add([info.objectName, info.deleted])
        }
    }

    @Requires(property = 'spec.name', value = 'ObjectStoreSpec')
    @Requires(property = 'listener', value = 'an extra parameter')
    @Singleton
    static class ExtraParameterListener {
        @ObjectStoreListener("examplestore")
        void onObject(ObjectInfo info, String name) {
        }
    }

    @Requires(property = 'spec.name', value = 'ObjectStoreSpec')
    @Requires(property = 'listener', value = 'no bucket')
    @Singleton
    static class NoBucketListener {
        @ObjectStoreListener
        void onObject(ObjectInfo info) {
        }
    }

    @Requires(property = 'spec.name', value = 'ObjectStoreSpec')
    @Singleton
    static class ObjectStoreHolder {

        @Inject
        @ObjectStore("examplestore")
        io.nats.client.ObjectStore objectStore

        @Inject
        @ObjectStore("examplestore2")
        io.nats.client.ObjectStore exampleStore2;
    }
}
