import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { OneObject } from "java:io.micronaut.context.typescript";
import { NatsListener, Subject } from "java:io.micronaut.nats.annotation";
import { ProductInfo } from "./ProductInfo";
// end::imports[]

@Requires({ property: "spec.name", value: "ProductInfoSerDesSpec" })
// tag::clazz[]
@OneObject
@NatsListener
export class ProductListener {
    readonly messages: ProductInfo[] = [];

    @Subject("product")
    receive(productInfo: ProductInfo): void { // <1>
        this.messages.push(productInfo);
    }
}
// end::clazz[]
