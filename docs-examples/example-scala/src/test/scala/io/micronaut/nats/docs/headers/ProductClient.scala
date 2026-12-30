package io.micronaut.nats.docs.headers

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.messaging.annotation.{MessageBody, MessageHeader}
import io.micronaut.nats.annotation.{NatsClient, Subject}
import io.nats.client.impl.Headers
import org.jspecify.annotations.Nullable
// end::imports[]

@Requires(property = "spec.name", value = "HeadersSpec")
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

  @Subject("products")
  @MessageHeader(name = "x-product-count", value = "20")
  def send(@MessageBody data: Array[Byte], @MessageHeader productSizes: java.util.List[String]): Unit // <4>

  @Subject("productHeader")
  def send(@MessageBody data: Array[Byte], headers: Headers): Unit // <5>
// end::clazz[]
