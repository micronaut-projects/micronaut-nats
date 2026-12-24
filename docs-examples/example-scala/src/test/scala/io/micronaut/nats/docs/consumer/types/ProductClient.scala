package io.micronaut.nats.docs.consumer.types

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.messaging.annotation.MessageHeader
import io.micronaut.nats.annotation.{NatsClient, Subject}
// end::imports[]

@Requires(property = "spec.name", value = "TypeBindingSpec")
// tag::clazz[]
@NatsClient
trait ProductClient:

  @Subject("product")
  def send(data: Array[Byte], @MessageHeader("x-product-count") count: Long): Unit
// end::clazz[]
