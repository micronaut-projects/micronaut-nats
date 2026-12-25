import { ApplicationContext } from "java:io.micronaut.context";
import { Property } from "java:io.micronaut.context.annotation";
import { TaskExecutors } from "java:io.micronaut.scheduling";
import { ExecuteOn } from "java:io.micronaut.scheduling.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { JetStreamManagement } from "java:io.nats.client";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { PullConsumerHelper } from "./PullConsumerHelper";

// the JetStream API and the pull consumer wait for the server
@ExecuteOn(TaskExecutors.BLOCKING)
@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "FirstPullTest" })
export class FirstPullTest {
    @Inject private readonly context!: ApplicationContext;

    @Inject private readonly jsm!: JetStreamManagement;

    @Test
    pullsFromAServerWithoutTheStream(): void {
        // other tests may have created the stream on the same server
        if ([...this.jsm.getStreamNames()].includes("events")) {
            this.jsm.deleteStream("events");
        }

        const messages = this.context.getBean(PullConsumerHelper).pullMessages();

        Assertions.assertEquals(0, messages.length);
        Assertions.assertTrue([...this.jsm.getStreamNames()].includes("events"));
    }
}
