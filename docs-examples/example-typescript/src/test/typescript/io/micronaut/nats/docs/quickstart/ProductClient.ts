import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { NatsClient, Subject } from "java:io.micronaut.nats.annotation";
import { provided, type bytes } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "QuickstartSpec" })
// tag::clazz[]
@NatsClient // <1>
export abstract class ProductClient {

    @Subject("product") // <2>
    send(data: bytes): Promise<void> { return provided(); } // <3>
}
// end::clazz[]
