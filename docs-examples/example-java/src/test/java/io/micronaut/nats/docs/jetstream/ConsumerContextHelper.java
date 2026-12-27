package io.micronaut.nats.docs.jetstream;

import io.micronaut.context.annotation.Requires;
// tag::imports[]
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer;
import io.nats.client.ConsumerContext;
import io.nats.client.FetchConsumer;
import io.nats.client.Message;
// end::imports[]
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.List;

@Requires(property = "spec.name", value = "JetstreamTest")
// tag::clazz[]
@Singleton
public class ConsumerContextHelper {

    private final ConsumerContext consumerContext;

    public ConsumerContextHelper(@JetStreamConsumer("order-processor") ConsumerContext consumerContext) { // <1>
        this.consumerContext = consumerContext;
    }

    public List<Message> fetchMessages() throws Exception {
        List<Message> messages = new ArrayList<>();
        try (FetchConsumer fetchConsumer = consumerContext.fetchMessages(2)) { // <2>
            Message message = fetchConsumer.nextMessage();
            while (message != null) {
                message.ack(); // <3>
                messages.add(message);
                message = fetchConsumer.nextMessage();
            }
        }
        return messages;
    }
}
// end::clazz[]
