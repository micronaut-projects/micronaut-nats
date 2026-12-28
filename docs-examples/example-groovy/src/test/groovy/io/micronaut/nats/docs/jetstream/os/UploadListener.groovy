package io.micronaut.nats.docs.jetstream.os

import io.micronaut.context.annotation.Requires

import java.util.concurrent.CopyOnWriteArrayList

// tag::imports[]
import io.micronaut.nats.jetstream.annotation.ObjectStoreListener
import io.nats.client.api.ObjectInfo
import io.nats.client.api.ObjectStoreWatchOption
import jakarta.inject.Singleton
// end::imports[]

@Requires(property = "spec.name", value = "ObjectStoreSpec")
// tag::clazz[]
@Singleton
class UploadListener {

    List<String> uploads = new CopyOnWriteArrayList<>()

    @ObjectStoreListener(bucket = "examplebucket", options = ObjectStoreWatchOption.IGNORE_DELETE) // <1>
    void onUpload(ObjectInfo info) { // <2>
        uploads.add(info.objectName)
    }
}
// end::clazz[]
