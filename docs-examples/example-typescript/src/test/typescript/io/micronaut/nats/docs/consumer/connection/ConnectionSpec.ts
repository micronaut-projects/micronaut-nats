import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Connection } from "java:io.nats.client";
import { Inject, Named } from "java:jakarta.inject";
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

    @Inject @Named("product-cluster") private readonly productCluster!: Connection;

    @Inject @Named("default") private readonly defaultConnection!: Connection;

    @Test
    async testProductClientAndListener(): Promise<void> {
        const { productClient, productListener, productCluster, defaultConnection } = this;
        const sent = productCluster.getStatistics().getOutMsgs();
        const sentByDefault = defaultConnection.getStatistics().getOutMsgs();
        // tag::producer[]
        await productClient.send(new TextEncoder().encode("connection-test"));
        // end::producer[]

        await eventually(() => productListener.messageLengths.length === 1);
        Assertions.assertEquals("connection-test", productListener.messageLengths[0]);
        // both connections lead to the same server: check that the named one is used
        Assertions.assertEquals(sent + 1, productCluster.getStatistics().getOutMsgs());
        Assertions.assertEquals(1, productCluster.getStatistics().getInMsgs());
        Assertions.assertEquals(sentByDefault, defaultConnection.getStatistics().getOutMsgs());
        Assertions.assertEquals(0, defaultConnection.getStatistics().getInMsgs());
    }
}
