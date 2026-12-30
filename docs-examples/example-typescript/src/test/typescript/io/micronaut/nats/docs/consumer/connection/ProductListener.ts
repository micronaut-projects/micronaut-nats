import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { OneObject } from "java:io.micronaut.context.typescript";
import { NatsListener, Subject } from "java:io.micronaut.nats.annotation";
import type { bytes } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "ConnectionSpec" })
// tag::clazz[]
@OneObject
@NatsListener
export class ProductListener {
    readonly messageLengths: string[] = [];

    @Subject({ value: "product", connection: "product-cluster" }) // <1>
    receive(data: bytes): void {
        this.messageLengths.push(new TextDecoder().decode(new Uint8Array(data)));
        console.log(`TypeScript received ${data.length} bytes from Nats`);
    }
}
// end::clazz[]
