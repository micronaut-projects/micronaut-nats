import { Requires } from "java:io.micronaut.context.annotation";
// tag::imports[]
import { PullConsumerRegistry } from "java:io.micronaut.nats.jetstream";
import { Message, PullSubscribeOptions } from "java:io.nats.client";
import { Singleton } from "java:jakarta.inject";
import { Duration } from "java:java.time";
// end::imports[]

@Requires({ property: "spec.name", value: "JetstreamTest" })
// tag::clazz[]
@Singleton
export class PullConsumerHelper {

    constructor(private readonly pullConsumerRegistry: PullConsumerRegistry) { // <1>
    }

    pullMessages(): Message[] {
        const pullSubscribeOptions = PullSubscribeOptions.builder().build();

        const jetStreamSubscription =
            this.pullConsumerRegistry.newPullConsumer("events.>", pullSubscribeOptions); // <2>

        const messages = jetStreamSubscription.fetch(2, Duration.ofSeconds(2)); // <3>
        messages.forEach(message => message.ack()); // <4>
        return [...messages];
    }
}
// end::clazz[]
