package io.micronaut.nats.docs.consumer.connection

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsListener, Subject}

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "ConnectionSpec")
// tag::clazz[]
@NatsListener
class ProductListener:

  val messages = CopyOnWriteArrayList[String]()

  @Subject(value = "product", connection = "product-cluster") // <1>
  def receive(data: Array[Byte]): Unit =
    messages.add(String(data))
    println(s"Scala received ${data.length} bytes from Nats")
// end::clazz[]
