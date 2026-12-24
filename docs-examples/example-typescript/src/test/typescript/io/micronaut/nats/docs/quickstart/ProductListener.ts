import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { OneObject } from "java:io.micronaut.context.typescript";
import { NatsListener, Subject } from "java:io.micronaut.nats.annotation";
import type { bytes } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "QuickstartSpec" })
// tag::clazz[]
@OneObject
@NatsListener // <1>
export class ProductListener {
    readonly messageLengths: string[] = [];

    @Subject("product") // <2>
    receive(data: bytes): void { // <3>
        this.messageLengths.push(new TextDecoder().decode(new Uint8Array(data)));
        console.log(`TypeScript received ${data.length} bytes from Nats`);
    }
}
// end::clazz[]
