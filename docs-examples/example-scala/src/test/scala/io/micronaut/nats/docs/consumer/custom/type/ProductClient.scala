package io.micronaut.nats.docs.consumer.custom.`type`

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.messaging.annotation.MessageHeader
import io.micronaut.nats.annotation.{NatsClient, Subject}
import org.jspecify.annotations.Nullable
// end::imports[]

@Requires(property = "spec.name", value = "ProductInfoSpec")
// tag::clazz[]
@NatsClient
@MessageHeader(name = "x-product-sealed", value = "true") // <1>
@MessageHeader(name = "productSize", value = "large")
trait ProductClient:

  @Subject("product")
  @MessageHeader(name = "x-product-count", value = "10") // <2>
  @MessageHeader(name = "productSize", value = "small")
  def send(data: Array[Byte]): Unit

  @Subject("product")
  def send(
    @Nullable @MessageHeader productSize: String, // <3>
    @MessageHeader("x-product-count") count: Long,
    data: Array[Byte]
  ): Unit
// end::clazz[]
