package io.micronaut.nats.docs.jetstream.kv

import io.micronaut.context.annotation.Property
import io.micronaut.nats.testcontainers.Nats
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import jakarta.inject.Inject
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

@MicronautTest
@Property(name = "spec.name", value = "KeyValueSpec")
class KeyValueSpec extends Specification implements TestPropertyProvider{
    @Inject KeyValueStoreHolder keyValueStoreHolder
    @Inject ConfigListener configListener

    void "simple producer"() {
        when:
        keyValueStoreHolder.put("test", "myvalue")

        then:
        keyValueStoreHolder.store.get("test").valueAsString == 'myvalue'
    }

    void "listener receives updates and deletes"() {
        when:
        keyValueStoreHolder.put("config.color", "blue")
        keyValueStoreHolder.store.delete("config.color")

        then:
        new PollingConditions(timeout: 10).eventually {
            configListener.updates == ["config.color=blue"]
            configListener.changes == ["PUT config.color blue", "DELETE config.color null"]
        }
    }

    @Override
    Map<String, String> getProperties() {
        Nats.properties
    }
}
