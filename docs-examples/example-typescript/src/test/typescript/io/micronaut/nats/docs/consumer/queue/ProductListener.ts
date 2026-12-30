import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { OneObject } from "java:io.micronaut.context.typescript";
import { NatsListener, Subject } from "java:io.micronaut.nats.annotation";
import type { bytes } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "QueueSpec" })
// tag::clazz[]
@OneObject
@NatsListener
export class ProductListener {
    readonly messageLengths: string[] = [];

    @Subject({ value: "product", queue: "product-queue" }) // <1>
    receiveByQueue1(data: bytes): void {
        this.messageLengths.push(new TextDecoder().decode(new Uint8Array(data)));
        console.log(`TypeScript received ${data.length} bytes from Nats`);
    }

    @Subject({ value: "product", queue: "product-queue" })
    receiveByQueue2(data: bytes): void {
        this.messageLengths.push(new TextDecoder().decode(new Uint8Array(data)));
        console.log(`TypeScript received ${data.length} bytes from Nats`);
    }
}
// end::clazz[]
