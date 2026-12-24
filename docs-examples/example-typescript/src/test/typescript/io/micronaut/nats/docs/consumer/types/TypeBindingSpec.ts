import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { eventually } from "../../Eventually";
import { ProductClient } from "./ProductClient";
import { ProductListener } from "./ProductListener";

@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "TypeBindingSpec" })
export class TypeBindingSpec {
    @Inject private readonly productClient!: ProductClient;

    @Inject private readonly productListener!: ProductListener;

    @Test
    async testBindingByType(): Promise<void> {
        const { productClient, productListener } = this;
        const body = new TextEncoder();
        // tag::producer[]
        await productClient.send(body.encode("body"), 20);
        await productClient.send(body.encode("body2"), 30);
        await productClient.send(body.encode("body3"), 40);
        // end::producer[]

        await eventually(() => productListener.messages.length === 3);
        for (const count of [20, 30, 40]) {
            const expected = `subject: [product], maxPayload: [1048576], subscriptionSubject: [product], x-productCount: [${count}]`;
            Assertions.assertTrue(productListener.messages.includes(expected), productListener.messages.join());
        }
    }
}
