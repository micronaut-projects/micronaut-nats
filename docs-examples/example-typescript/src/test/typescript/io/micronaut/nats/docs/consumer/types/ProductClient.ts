import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { MessageHeader } from "java:io.micronaut.messaging.annotation";
import { NatsClient, Subject } from "java:io.micronaut.nats.annotation";
import { provided, type bytes, type long } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "TypeBindingSpec" })
// tag::clazz[]
@NatsClient // <1>
export abstract class ProductClient {

    @Subject("product") // <2>
    send(data: bytes, @MessageHeader("x-product-count") count: long): Promise<void> { return provided(); } // <3>
}
// end::clazz[]
