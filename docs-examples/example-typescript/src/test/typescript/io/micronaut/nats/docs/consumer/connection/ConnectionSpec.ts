import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { eventually } from "../../Eventually";
import { ProductClient } from "./ProductClient";
import { ProductListener } from "./ProductListener";

@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "ConnectionSpec" })
@Property({ name: "nats.product-cluster.addresses", value: "${nats.addresses}" })
export class ConnectionSpec {
    @Inject private readonly productClient!: ProductClient;

    @Inject private readonly productListener!: ProductListener;

    @Test
    async testProductClientAndListener(): Promise<void> {
        const { productClient, productListener } = this;
        // tag::producer[]
        await productClient.send(new TextEncoder().encode("connection-test"));
        // end::producer[]

        await eventually(() => productListener.messageLengths.length === 1);
        Assertions.assertEquals("connection-test", productListener.messageLengths[0]);
    }
}
