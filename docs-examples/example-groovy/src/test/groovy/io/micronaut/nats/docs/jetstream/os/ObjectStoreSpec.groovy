package io.micronaut.nats.docs.jetstream.os

import io.micronaut.context.annotation.Property
import io.micronaut.nats.testcontainers.Nats
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import jakarta.inject.Inject
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

@MicronautTest
@Property(name = "spec.name", value = "ObjectStoreSpec")
class ObjectStoreSpec extends Specification implements TestPropertyProvider{
    @Inject ObjectStoreHolder objectStoreHolder
    @Inject UploadListener uploadListener

    void "simple producer"() {

        when:
        objectStoreHolder.put("test", new ByteArrayInputStream("myvalue".getBytes()))

        then:
        objectStoreHolder.store.getInfo("test") != null
    }

    void "listener receives uploads"() {
        when:
        objectStoreHolder.put("upload.txt", new ByteArrayInputStream("content".getBytes()))

        then:
        new PollingConditions(timeout: 10).eventually {
            uploadListener.uploads.contains("upload.txt")
        }
    }

    @Override
    Map<String, String> getProperties() {
        Nats.properties
    }
}
