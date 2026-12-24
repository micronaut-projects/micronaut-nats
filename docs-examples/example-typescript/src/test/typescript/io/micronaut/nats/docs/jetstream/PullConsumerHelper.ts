import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { PullConsumerRegistry } from "java:io.micronaut.nats.jetstream";
import { JetStreamManagement, Message, PullSubscribeOptions } from "java:io.nats.client";
import { ConsumerConfiguration } from "java:io.nats.client.api";
import { Singleton } from "java:jakarta.inject";
import { Duration } from "java:java.time";
// end::imports[]

@Requires({ property: "spec.name", value: "JetstreamTest" })
// tag::clazz[]
@Singleton
export class PullConsumerHelper {

    constructor(private readonly pullConsumerRegistry: PullConsumerRegistry, // <1>
                private readonly jetStreamManagement: JetStreamManagement) {
    }

    pullMessages(): Message[] {
        this.jetStreamManagement.addOrUpdateConsumer("events",
            ConsumerConfiguration.builder()
                .durable("pull-consumer")
                .filterSubject("events.>")
                .ackWait(Duration.ofMillis(2500))
                .build());
        const pullSubscribeOptions = PullSubscribeOptions.bind("events", "pull-consumer");

        const jetStreamSubscription =
            this.pullConsumerRegistry.newPullConsumer("events.>", pullSubscribeOptions); // <2>
        try {
            const messages = jetStreamSubscription.fetch(2, Duration.ofSeconds(2)); // <3>
            messages.forEach(message => message.ack()); // <4>
            return [...messages];
        } finally {
            jetStreamSubscription.unsubscribe();
        }
    }
}
// end::clazz[]
