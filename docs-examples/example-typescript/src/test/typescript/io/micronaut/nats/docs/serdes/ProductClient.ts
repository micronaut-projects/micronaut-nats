import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { MessageBody } from "java:io.micronaut.messaging.annotation";
import { NatsClient, Subject } from "java:io.micronaut.nats.annotation";
import { provided } from "micronaut";
import { ProductInfo } from "./ProductInfo";
// end::imports[]

@Requires({ property: "spec.name", value: "ProductInfoSerDesSpec" })
// tag::clazz[]
@NatsClient
export abstract class ProductClient {

    @Subject("product")
    send(@MessageBody data: ProductInfo): Promise<void> { return provided(); }
}
// end::clazz[]
