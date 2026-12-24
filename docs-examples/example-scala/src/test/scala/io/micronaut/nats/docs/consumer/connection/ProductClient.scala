package io.micronaut.nats.docs.consumer.connection

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsClient, Subject}
// end::imports[]

@Requires(property = "spec.name", value = "ConnectionSpec")
// tag::clazz[]
@NatsClient
trait ProductClient:

  @Subject(value = "product", connection = "product-cluster") // <1>
  def send(data: Array[Byte]): Unit
// end::clazz[]
