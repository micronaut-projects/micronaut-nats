package io.micronaut.nats.docs.jetstream

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer
import io.micronaut.nats.jetstream.annotation.JetStreamListener
import java.util.*
// end::imports[]

@Requires(property = "spec.name", value = "JetstreamSpec")
// tag::clazz[]
@JetStreamListener // <1>
class OrderListener {

    val orders: MutableList<ByteArray> = Collections.synchronizedList(ArrayList())

    @JetStreamConsumer("order-listener") // <2>
    fun receive(data: ByteArray) {
        orders.add(data)
    }
}
// end::clazz[]
