import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { eventually } from "../../../Eventually";
import { ProductClient } from "./ProductClient";
import { ProductListener } from "./ProductListener";

@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "SIDSpec" })
export class SIDSpec {
    @Inject private readonly productClient!: ProductClient;

    @Inject private readonly productListener!: ProductListener;

    @Test
    async testUsingACustomAnnotationBinder(): Promise<void> {
        const { productClient, productListener } = this;
        // tag::producer[]
        await productClient.send(new TextEncoder().encode("body"));
        await productClient.send(new TextEncoder().encode("body2"));
        await productClient.send(new TextEncoder().encode("body3"));
        // end::producer[]

        await eventually(() => productListener.messages.length === 3);
        Assertions.assertTrue(productListener.messages.every(sid => /^\d+$/.test(sid)), productListener.messages.join());
    }
}
