from micronaut.context.annotation import Requires
# tag::imports[]
from micronaut.nats.jetstream.annotation import JetStreamConsumer, JetStreamListener
# end::imports[]


@Requires(property="spec.name", value="JetstreamTest")
# tag::clazz[]
@JetStreamListener  # <1>
class OrderListener:

    def __init__(self):
        self.orders: list[bytes] = []

    @JetStreamConsumer("order-listener")  # <2>
    def receive(self, data: bytes) -> None:
        self.orders.append(bytes(data))
# end::clazz[]
