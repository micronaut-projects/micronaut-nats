import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { MessageBody } from "java:io.micronaut.messaging.annotation";
import { Subject } from "java:io.micronaut.nats.annotation";
import { JetStreamClient } from "java:io.micronaut.nats.jetstream.annotation";
import { PublishOptions } from "java:io.nats.client";
import { PublishAck } from "java:io.nats.client.api";
import { provided, type bytes } from "micronaut";
// end::imports[]

@Requires({ property: "spec.name", value: "JetstreamTest" })
// tag::clazz[]
@JetStreamClient
export abstract class ProductClient {

    send(@Subject subject: string,
         @MessageBody data: bytes,
         publishOptions: PublishOptions): Promise<PublishAck> { return provided(); } // <1>
}
// end::clazz[]
