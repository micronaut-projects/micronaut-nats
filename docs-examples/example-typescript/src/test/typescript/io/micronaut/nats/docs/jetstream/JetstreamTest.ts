import { Property } from "java:io.micronaut.context.annotation";
import { TaskExecutors } from "java:io.micronaut.scheduling";
import { ExecuteOn } from "java:io.micronaut.scheduling.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { JetStreamManagement, PublishOptions } from "java:io.nats.client";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { eventually } from "../Eventually";
import { ProductClient } from "./ProductClient";
import { ProductListener } from "./ProductListener";
import { PullConsumerHelper } from "./PullConsumerHelper";

// the JetStream API and the pull consumer wait for the server
@ExecuteOn(TaskExecutors.BLOCKING)
@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "JetstreamTest" })
export class JetstreamTest {
    @Inject private readonly productClient!: ProductClient;

    @Inject private readonly productListener!: ProductListener;

    @Inject private readonly pullConsumerHelper!: PullConsumerHelper;

    @Inject private readonly jsm!: JetStreamManagement;

    @Test
    async simplePublisher(): Promise<void> {
        const { productClient, productListener, jsm } = this;
        const body = new TextEncoder();
        // tag::producer[]
        const ack = await productClient.send("myevents.one", body.encode("ghi"),
            PublishOptions.builder()
                .messageId("id00001")
                .expectedStream("myevents")
                .build());

        await productClient.send("myevents.two", body.encode("jkl"),
            PublishOptions.builder()
                .messageId("id00002")
                .expectedStream("myevents")
                .expectedLastMsgId("id00001")
                .expectedLastSequence(ack.getSeqno())
                .build());
        // end::producer[]

        await eventually(() => productListener.messages.length === 2);
        Assertions.assertEquals("ghi,jkl", productListener.messages.join());
        Assertions.assertEquals(2, jsm.getStreamInfo("myevents").getStreamState().getMsgCount());
    }

    @Test
    async pullConsumer(): Promise<void> {
        const { productClient, pullConsumerHelper } = this;
        const body = new TextEncoder();
        const ack = await productClient.send("events.three", body.encode("ghi"),
            PublishOptions.builder()
                .messageId("id00001")
                .expectedStream("events")
                .build());
        await productClient.send("events.four", body.encode("jkl"),
            PublishOptions.builder()
                .messageId("id00002")
                .expectedStream("events")
                .expectedLastMsgId("id00001")
                .expectedLastSequence(ack.getSeqno())
                .build());

        const messages = pullConsumerHelper.pullMessages();
        Assertions.assertEquals("events.three,events.four", messages.map(message => message.getSubject()).join());
    }
}
