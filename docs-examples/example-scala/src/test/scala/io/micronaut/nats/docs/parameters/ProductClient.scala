package io.micronaut.nats.docs.parameters

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsClient, Subject}
// end::imports[]

@Requires(property = "spec.name", value = "BindingSpec")
// tag::clazz[]
@NatsClient
trait ProductClient:

  @Subject("product") // <1>
  def send(data: Array[Byte]): Unit

  def send(@Subject subject: String, data: Array[Byte]): Unit // <2>
// end::clazz[]
