import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { NatsClient, Subject } from "java:io.micronaut.nats.annotation";
import { provided, type bytes } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "ConnectionSpec" })
// tag::clazz[]
@NatsClient
export abstract class ProductClient {

    @Subject({ value: "product", connection: "product-cluster" }) // <1>
    send(data: bytes): Promise<void> { return provided(); }
}
// end::clazz[]
