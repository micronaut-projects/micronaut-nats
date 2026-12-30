import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { OneObject } from "java:io.micronaut.context.typescript";
import { JetStreamListener, PushConsumer } from "java:io.micronaut.nats.jetstream.annotation";
import type { bytes } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "JetstreamTest" })
// tag::clazz[]
@OneObject
@JetStreamListener // <1>
export class ProductListener {
    readonly messages: string[] = [];

    @PushConsumer({ value: "myevents", subject: "myevents.>", durable: "test" }) // <2>
    receive(data: bytes): void {
        this.messages.push(new TextDecoder().decode(new Uint8Array(data)));
    }
}
// end::clazz[]
