package io.micronaut.nats.docs.jetstream

import io.micronaut.context.annotation.Requires

// tag::imports[]
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.nats.client.ConsumerContext
import io.nats.client.Message
// end::imports[]
import jakarta.inject.Singleton

@Requires(property = "spec.name", value = "JetstreamSpec")
// tag::clazz[]
@Singleton
class ConsumerContextHelper(@JetStreamConsumer("order-processor") private val consumerContext: ConsumerContext) { // <1>

    fun fetchMessages(): List<Message> {
        val messages = mutableListOf<Message>()
        consumerContext.fetchMessages(2).use { fetchConsumer -> // <2>
            var message = fetchConsumer.nextMessage()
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
