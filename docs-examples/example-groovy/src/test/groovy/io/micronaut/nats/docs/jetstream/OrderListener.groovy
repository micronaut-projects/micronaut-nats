package io.micronaut.nats.docs.jetstream

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.micronaut.nats.jetstream.annotation.JetStreamListener

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "JetstreamSpec")
// tag::clazz[]
@JetStreamListener // <1>
class OrderListener {

    CopyOnWriteArrayList<byte[]> orders = []

    @JetStreamConsumer("order-listener") // <2>
    void receive(byte[] data) {
        orders << data
    }
}
// end::clazz[]
