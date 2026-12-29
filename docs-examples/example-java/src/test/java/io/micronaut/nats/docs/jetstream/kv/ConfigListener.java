package io.micronaut.nats.docs.jetstream.kv;

import io.micronaut.context.annotation.Requires;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// tag::imports[]
import io.micronaut.messaging.annotation.MessageBody;
import io.micronaut.nats.jetstream.annotation.Key;
import io.micronaut.nats.jetstream.annotation.KeyValueListener;
import io.micronaut.nats.jetstream.annotation.Revision;
import io.nats.client.api.KeyValueOperation;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
// end::imports[]

@Requires(property = "spec.name", value = "KeyValueTest")
// tag::clazz[]
@Singleton
public class ConfigListener {

    final List<String> updates = new CopyOnWriteArrayList<>();
    final List<String> changes = new CopyOnWriteArrayList<>();

    @KeyValueListener(bucket = "examplebucket", keys = "config.>") // <1>
    void onUpdate(@MessageBody String value, @Key String key, @Revision long revision) { // <2>
        updates.add(key + "=" + value);
        System.out.println("Java received revision " + revision + " of " + key);
    }

    @KeyValueListener(bucket = "examplebucket", keys = "config.>")
    void onChange(@Nullable String value, @Key String key, KeyValueOperation operation) { // <3>
        changes.add(operation + " " + key + " " + value);
    }
}
// end::clazz[]
