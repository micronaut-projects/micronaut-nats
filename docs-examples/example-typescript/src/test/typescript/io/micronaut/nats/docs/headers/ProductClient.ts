import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { MessageBody, MessageHeader } from "java:io.micronaut.messaging.annotation";
import { NatsClient, Subject } from "java:io.micronaut.nats.annotation";
import { Headers } from "java:io.nats.client.impl";
import { provided, type bytes, type long } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "HeadersSpec" })
// tag::clazz[]
@NatsClient
@MessageHeader({ name: "x-product-sealed", value: "true" }) // <1>
@MessageHeader({ name: "productSize", value: "large" })
export abstract class ProductClient {

    @Subject("product")
    @MessageHeader({ name: "x-product-count", value: "10" }) // <2>
    @MessageHeader({ name: "productSize", value: "small" })
    send(data: bytes): Promise<void> { return provided(); }

    @Subject("product")
    sendWithSize(@MessageHeader productSize: string | null, // <3>
                 @MessageHeader("x-product-count") count: long,
                 @MessageBody data: bytes): Promise<void> { return provided(); }

    @Subject("products")
    @MessageHeader({ name: "x-product-count", value: "20" })
    sendWithSizes(@MessageBody data: bytes,
                  @MessageHeader productSizes: string[]): Promise<void> { return provided(); } // <4>

    @Subject("productHeader")
    sendWithHeaders(@MessageBody data: bytes, headers: Headers): Promise<void> { return provided(); } // <5>
}
// end::clazz[]
