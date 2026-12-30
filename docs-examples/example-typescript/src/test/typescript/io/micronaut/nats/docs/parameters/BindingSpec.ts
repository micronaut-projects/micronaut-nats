import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { eventually } from "../Eventually";
import { ProductClient } from "./ProductClient";
import { ProductListener } from "./ProductListener";

@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "BindingSpec" })
export class BindingSpec {
    @Inject private readonly productClient!: ProductClient;

    @Inject private readonly productListener!: ProductListener;

    @Test
    async testDynamicBinding(): Promise<void> {
        const { productClient, productListener } = this;
        // tag::producer[]
        await productClient.send(new TextEncoder().encode("message body"));
        await productClient.sendTo("product", new TextEncoder().encode("message body2"));
        // end::producer[]

        await eventually(() => productListener.messageLengths.length === 2);
        Assertions.assertEquals("12,13", [...productListener.messageLengths].sort().join());
    }
}
