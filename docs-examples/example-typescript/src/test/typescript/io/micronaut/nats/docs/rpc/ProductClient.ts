import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { NatsClient, Subject } from "java:io.micronaut.nats.annotation";
import { Mono } from "java:reactor.core.publisher";
import { provided } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "RpcUppercaseSpec" })
// tag::clazz[]
@NatsClient
export abstract class ProductClient {

    @Subject("product")
    send(data: string): Mono<string> { return provided(); } // <1>

    @Subject("product")
    sendReactive(data: string): AsyncIterable<string> { return provided(); } // <2>
}
// end::clazz[]
