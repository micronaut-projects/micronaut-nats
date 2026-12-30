package io.micronaut.nats.docs.rpc

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsClient, Subject}
import org.reactivestreams.Publisher
// end::imports[]

@Requires(property = "spec.name", value = "RpcUppercaseSpec")
// tag::clazz[]
@NatsClient
trait ProductClient:

  @Subject("product")
  def send(data: String): String // <1>

  @Subject("product")
  def sendReactive(data: String): Publisher[String] // <2>
// end::clazz[]
