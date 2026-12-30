import { Property } from "java:io.micronaut.context.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Connection } from "java:io.nats.client";
import { Headers } from "java:io.nats.client.impl";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { eventually } from "../Eventually";
import { ProductClient } from "./ProductClient";
import { ProductListener } from "./ProductListener";

@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "HeadersSpec" })
export class HeadersSpec {
    @Inject private readonly productClient!: ProductClient;

    @Inject private readonly productListener!: ProductListener;

    @Inject private readonly connection!: Connection;

    @Test
    async testPublishingAndReceivingHeaders(): Promise<void> {
        const { productClient, productListener, connection } = this;
        const bodies: string[] = [];
        connection.createDispatcher(message => {
            bodies.push(`${message.getHeaders()?.getFirst("productSize") ?? null}: ${new TextDecoder().decode(new Uint8Array(message.getData()))}`);
        }).subscribe("product");
        const body = new TextEncoder();
        // tag::producer[]
        await productClient.send(body.encode("body"));
        await productClient.sendWithSize("medium", 20, body.encode("body2"));
        await productClient.sendWithSize(null, 30, body.encode("body3"));

        const headers = new Headers();
        headers.put("productSize", "large");
        headers.put("x-product-count", "40");
        await productClient.sendWithHeaders(body.encode("body4"), headers);
        await productClient.sendWithSizes(body.encode("body5"), ["xtra-small", "xtra-large"]);
        // end::producer[]

        await eventually(() => productListener.messageProperties.length === 6);
        Assertions.assertEquals(
            "true|10|small,true|20|medium,true|20|xtra-large,true|20|xtra-small,true|30|null,true|40|large",
            [...productListener.messageProperties].sort().join()
        );
        await eventually(() => bodies.length === 3);
        Assertions.assertEquals("small: body,medium: body2,null: body3", bodies.join());
    }
}
