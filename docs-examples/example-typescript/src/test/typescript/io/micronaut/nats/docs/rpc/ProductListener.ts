import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { NatsListener, Subject } from "java:io.micronaut.nats.annotation";
// end::imports[]

@Requires({ property: "spec.name", value: "RpcUppercaseSpec" })
// tag::clazz[]
@NatsListener
export class ProductListener {

    @Subject("product")
    toUpperCase(data: string): string { // <1>
        return data.toUpperCase(); // <2>
    }
}
// end::clazz[]
