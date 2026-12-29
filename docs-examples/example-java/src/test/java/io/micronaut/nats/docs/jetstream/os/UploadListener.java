package io.micronaut.nats.docs.jetstream.os;

import io.micronaut.context.annotation.Requires;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// tag::imports[]
import io.micronaut.nats.jetstream.annotation.ObjectStoreListener;
import io.nats.client.api.ObjectInfo;
import io.nats.client.api.ObjectStoreWatchOption;
import jakarta.inject.Singleton;
// end::imports[]

@Requires(property = "spec.name", value = "ObjectStoreTest")
// tag::clazz[]
@Singleton
public class UploadListener {

    final List<String> uploads = new CopyOnWriteArrayList<>();

    @ObjectStoreListener(bucket = "examplebucket", options = ObjectStoreWatchOption.IGNORE_DELETE) // <1>
    void onUpload(ObjectInfo info) { // <2>
        uploads.add(info.getObjectName());
    }
}
// end::clazz[]
