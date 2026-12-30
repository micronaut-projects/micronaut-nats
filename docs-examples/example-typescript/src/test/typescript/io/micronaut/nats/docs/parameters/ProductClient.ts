import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { NatsClient, Subject } from "java:io.micronaut.nats.annotation";
import { provided, type bytes } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "BindingSpec" })
// tag::clazz[]
@NatsClient
export abstract class ProductClient {

    @Subject("product") // <1>
    send(data: bytes): Promise<void> { return provided(); }

    sendTo(@Subject subject: string, data: bytes): Promise<void> { return provided(); } // <2>
}
// end::clazz[]
