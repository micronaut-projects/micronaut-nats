package io.micronaut.nats.docs.consumer.queue

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsClient, Subject}
// end::imports[]

@Requires(property = "spec.name", value = "QueueSpec")
// tag::clazz[]
@NatsClient
trait ProductClient:

  @Subject("product")
  def send(data: Array[Byte]): Unit
// end::clazz[]
