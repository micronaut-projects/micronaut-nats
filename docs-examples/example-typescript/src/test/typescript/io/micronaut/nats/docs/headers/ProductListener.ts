import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { OneObject } from "java:io.micronaut.context.typescript";
import { MessageBody, MessageHeader } from "java:io.micronaut.messaging.annotation";
import { NatsListener, Subject } from "java:io.micronaut.nats.annotation";
import { Headers } from "java:io.nats.client.impl";
import type { bytes, long } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "HeadersSpec" })
// tag::clazz[]
@OneObject
@NatsListener
export class ProductListener {
    readonly messageProperties: string[] = [];

    @Subject("product")
    receive(data: bytes,
            @MessageHeader("x-product-sealed") sealed: boolean, // <1>
            @MessageHeader("x-product-count") count: long, // <2>
            @MessageHeader productSize: string | null): void { // <3>
        this.messageProperties.push(`${sealed}|${count}|${productSize}`);
    }

    @Subject("products")
    receiveSizes(@MessageBody data: bytes,
                 @MessageHeader("x-product-sealed") sealed: boolean,
                 @MessageHeader("x-product-count") count: long,
                 @MessageHeader productSizes: string[]): void { // <4>
        for (const productSize of productSizes) {
            this.messageProperties.push(`${sealed}|${count}|${productSize}`);
        }
    }

    @Subject("productHeader")
    receiveHeaders(@MessageBody data: bytes, headers: Headers): void { // <5>
        const sealed = headers.getFirst("x-product-sealed");
        const count = headers.getFirst("x-product-count");
        const productSize = headers.getFirst("productSize");
        this.messageProperties.push(`${sealed}|${count}|${productSize}`);
    }
}
// end::clazz[]
