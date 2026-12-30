package io.micronaut.nats.docs.quickstart

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsClient, Subject}
// end::imports[]

@Requires(property = "spec.name", value = "QuickstartSpec")
// tag::clazz[]
@NatsClient // <1>
trait ProductClient:

  @Subject("product") // <2>
  def send(data: Array[Byte]): Unit // <3>
// end::clazz[]
