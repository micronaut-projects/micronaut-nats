package io.micronaut.nats.docs.jetstream.kv;

import io.micronaut.context.annotation.Property;
import io.micronaut.nats.testcontainers.Nats;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import io.nats.client.JetStreamApiException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;

@MicronautTest
@Property(name = "spec.name", value = "KeyValueTest")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KeyValueTest implements TestPropertyProvider {

    @Test
    void simpleTest(KeyValueStoreHolder keyValueStoreHolder) throws JetStreamApiException, IOException {
        keyValueStoreHolder.put("test", "myvalue");

        Assertions.assertEquals("myvalue", keyValueStoreHolder.store.get("test").getValueAsString());
    }

    @Test
    void listenerTest(KeyValueStoreHolder keyValueStoreHolder, ConfigListener configListener)
        throws JetStreamApiException, IOException {
        keyValueStoreHolder.put("config.color", "blue");
        keyValueStoreHolder.store.delete("config.color");

        await().atMost(10, SECONDS).untilAsserted(() -> {
            Assertions.assertEquals(List.of("config.color=blue"), configListener.updates);
            Assertions.assertEquals(List.of("PUT config.color blue", "DELETE config.color null"), configListener.changes);
        });
    }

    @Override
    public Map<String, String> getProperties() {
        return Nats.getProperties();
    }
}
