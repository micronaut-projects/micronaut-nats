import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { OneObject } from "java:io.micronaut.context.typescript";
import { NatsListener, Subject } from "java:io.micronaut.nats.annotation";
import { Connection, Message, Subscription } from "java:io.nats.client";
import { Headers } from "java:io.nats.client.impl";
import type { bytes } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "TypeBindingSpec" })
// tag::clazz[]
@OneObject
@NatsListener
export class ProductListener {
    readonly messages: string[] = [];

    @Subject("product")
    receive(data: bytes,
            message: Message,
            connection: Connection,
            subscription: Subscription,
            headers: Headers): void { // <1>
        this.messages.push(
            `subject: [${message.getSubject()}], maxPayload: [${connection.getMaxPayload()}], ` +
            `subscriptionSubject: [${subscription.getSubject()}], x-productCount: [${headers.getFirst("x-product-count")}]`
        );
    }
}
// end::clazz[]
