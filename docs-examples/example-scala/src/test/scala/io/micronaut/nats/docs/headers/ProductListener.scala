package io.micronaut.nats.docs.headers

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.messaging.annotation.{MessageBody, MessageHeader}
import io.micronaut.nats.annotation.{NatsListener, Subject}
import io.nats.client.impl.Headers
import org.jspecify.annotations.Nullable

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "HeadersSpec")
// tag::clazz[]
@NatsListener
class ProductListener:

  val messageProperties = CopyOnWriteArrayList[String]()

  @Subject("product")
  def receive(
    data: Array[Byte],
    @MessageHeader("x-product-sealed") isSealed: Boolean, // <1>
    @MessageHeader("x-product-count") count: Long, // <2>
    @Nullable @MessageHeader productSize: String // <3>
  ): Unit =
    messageProperties.add(s"$isSealed|$count|$productSize")

  @Subject("products")
  def receive(
    @MessageBody data: Array[Byte],
    @MessageHeader("x-product-sealed") isSealed: Boolean,
    @MessageHeader("x-product-count") count: Long,
    @MessageHeader productSizes: java.util.List[String] // <4>
  ): Unit =
    productSizes.forEach(productSize => messageProperties.add(s"$isSealed|$count|$productSize"))

  @Subject("productHeader")
  def receive(@MessageBody data: Array[Byte], headers: Headers): Unit = // <5>
    messageProperties.add(
      s"${headers.getFirst("x-product-sealed")}|${headers.getFirst("x-product-count")}|${headers.getFirst("productSize")}"
    )
// end::clazz[]
