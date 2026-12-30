import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { eventually } from "../../Eventually";
import { ProductClient } from "./ProductClient";
import { ProductListener } from "./ProductListener";

@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "QueueSpec" })
export class QueueSpec {
    @Inject private readonly productClient!: ProductClient;

    @Inject private readonly productListener!: ProductListener;

    @Test
    async testProductClientAndListener(): Promise<void> {
        const { productClient, productListener } = this;
        // tag::producer[]
        await productClient.send(new TextEncoder().encode("queue-test"));
        // end::producer[]

        await eventually(() => productListener.messageLengths.length > 0);
        // the other member of the queue group must not get it too
        await new Promise<void>(resolve => setTimeout(resolve, 200));
        Assertions.assertEquals("queue-test", productListener.messageLengths.join());
    }
}
