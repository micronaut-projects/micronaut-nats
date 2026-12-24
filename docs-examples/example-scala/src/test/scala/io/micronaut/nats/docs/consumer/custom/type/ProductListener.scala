package io.micronaut.nats.docs.consumer.custom.`type`

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsListener, Subject}

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "ProductInfoSpec")
// tag::clazz[]
@NatsListener
class ProductListener:

  val messages = CopyOnWriteArrayList[ProductInfo]()

  @Subject("product")
  def receive(data: Array[Byte], productInfo: ProductInfo): Unit = // <1>
    messages.add(productInfo)
// end::clazz[]
