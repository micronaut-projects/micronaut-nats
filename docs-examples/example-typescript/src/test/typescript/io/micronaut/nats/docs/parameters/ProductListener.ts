import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { OneObject } from "java:io.micronaut.context.typescript";
import { NatsListener, Subject } from "java:io.micronaut.nats.annotation";
import type { bytes, int } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "BindingSpec" })
// tag::clazz[]
@OneObject
@NatsListener
export class ProductListener {
    readonly messageLengths: int[] = [];

    @Subject("product") // <1>
    receive(data: bytes): void {
        this.messageLengths.push(data.length);
    }
}
// end::clazz[]
