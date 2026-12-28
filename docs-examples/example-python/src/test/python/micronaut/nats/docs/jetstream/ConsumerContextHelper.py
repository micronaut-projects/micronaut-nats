from typing import Annotated

from micronaut.context.annotation import Requires
# tag::imports[]
from micronaut.nats.jetstream.annotation import JetStreamConsumer
from io.nats.client import ConsumerContext, Message
# end::imports[]
from jakarta.inject import Singleton


@Requires(property="spec.name", value="JetstreamTest")
# tag::clazz[]
@Singleton
class ConsumerContextHelper:

    def __init__(self, consumer_context: Annotated[ConsumerContext, JetStreamConsumer("order-processor")]):  # <1>
        self.consumer_context = consumer_context

    def fetch_messages(self) -> list[Message]:
        messages = []
        fetch_consumer = self.consumer_context.fetchMessages(2)  # <2>
        try:
            message = fetch_consumer.nextMessage()
            while message is not None:
                message.ack()  # <3>
                messages.append(message)
                message = fetch_consumer.nextMessage()
        finally:
            fetch_consumer.close()
        return messages
# end::clazz[]
