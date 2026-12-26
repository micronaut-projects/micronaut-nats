package io.micronaut.nats.docs.jetstream

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.jetstream.annotation.{JetStreamListener, PushConsumer}

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "JetstreamTest")
// tag::clazz[]
@JetStreamListener // <1>
class ProductListener:

  val messages = CopyOnWriteArrayList[String]()

  @PushConsumer(value = "myevents", subject = "myevents.>", durable = "test") // <2>
  def receive(data: Array[Byte]): Unit =
    messages.add(String(data))
// end::clazz[]
