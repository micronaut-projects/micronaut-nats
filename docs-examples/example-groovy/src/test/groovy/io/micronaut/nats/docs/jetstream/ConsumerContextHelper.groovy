package io.micronaut.nats.docs.jetstream

import io.micronaut.context.annotation.Requires

// tag::imports[]
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.nats.client.ConsumerContext
import io.nats.client.FetchConsumer
import io.nats.client.Message
// end::imports[]
import jakarta.inject.Singleton

@Requires(property = "spec.name", value = "JetstreamSpec")
// tag::clazz[]
@Singleton
class ConsumerContextHelper {

    private final ConsumerContext consumerContext

    ConsumerContextHelper(@JetStreamConsumer("order-processor") ConsumerContext consumerContext) { // <1>
        this.consumerContext = consumerContext
    }

    List<Message> fetchMessages() throws Exception {
        List<Message> messages = []
        try (FetchConsumer fetchConsumer = consumerContext.fetchMessages(2)) { // <2>
            Message message = fetchConsumer.nextMessage()
            while (message != null) {
                message.ack() // <3>
                messages.add(message)
                message = fetchConsumer.nextMessage()
            }
        }
        return messages
    }
}
// end::clazz[]
