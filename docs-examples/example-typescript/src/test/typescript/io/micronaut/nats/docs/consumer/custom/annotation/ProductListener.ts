import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { OneObject } from "java:io.micronaut.context.typescript";
import { NatsListener, Subject } from "java:io.micronaut.nats.annotation";
import type { bytes } from "micronaut";
import { SID } from "./SID";
// end::imports[]

@Requires({ property: "spec.name", value: "SIDSpec" })
// tag::clazz[]
@OneObject
@NatsListener
export class ProductListener {
    readonly messages: string[] = [];

    @Subject("product")
    receive(data: bytes, @SID sid: string): void { // <1>
        this.messages.push(sid);
    }
}
// end::clazz[]
