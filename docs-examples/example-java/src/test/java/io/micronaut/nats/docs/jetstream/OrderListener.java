package io.micronaut.nats.docs.jetstream;

import io.micronaut.context.annotation.Requires;
// tag::imports[]
import io.micronaut.nats.jetstream.annotation.JetStreamConsumer;
import io.micronaut.nats.jetstream.annotation.JetStreamListener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
// end::imports[]

@Requires(property = "spec.name", value = "JetstreamTest")
// tag::clazz[]
@JetStreamListener // <1>
public class OrderListener {

    List<byte[]> orders = Collections.synchronizedList(new ArrayList<>());

    @JetStreamConsumer("order-listener") // <2>
    public void receive(byte[] data) {
        orders.add(data);
    }
}
// end::clazz[]
