import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { KeyValueStore } from "java:io.micronaut.nats.jetstream.annotation";
import { KeyValue } from "java:io.nats.client";
import { Inject, Singleton } from "java:jakarta.inject";
// end::imports[]

@Requires({ property: "spec.name", value: "KeyValueTest" })
// tag::clazz[]
@Singleton
export class KeyValueStoreHolder {
    @Inject
    @KeyValueStore("examplebucket")
    readonly store!: KeyValue; // <1>

    put(key: string, value: string): void {
        this.store.put(key, value);
    }
}
// end::clazz[]
