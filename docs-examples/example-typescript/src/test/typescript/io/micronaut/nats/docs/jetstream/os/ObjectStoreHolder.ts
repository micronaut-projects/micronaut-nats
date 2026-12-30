import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { ObjectStore } from "java:io.micronaut.nats.jetstream.annotation";
import { ObjectStore as NatsObjectStore } from "java:io.nats.client";
import { Inject, Singleton } from "java:jakarta.inject";
import { InputStream } from "java:java.io";
// end::imports[]

@Requires({ property: "spec.name", value: "ObjectStoreTest" })
// tag::clazz[]
@Singleton
export class ObjectStoreHolder {
    @Inject
    @ObjectStore("examplebucket")
    readonly store!: NatsObjectStore; // <1>

    put(key: string, inputStream: InputStream): void {
        this.store.put(key, inputStream);
    }
}
// end::clazz[]
