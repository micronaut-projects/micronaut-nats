package io.micronaut.nats.docs.consumer.queue

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsListener, Subject}

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "QueueSpec")
// tag::clazz[]
@NatsListener
class ProductListener:

  val messages = CopyOnWriteArrayList[String]()

  @Subject(value = "product", queue = "product-queue") // <1>
  def receiveByQueue1(data: Array[Byte]): Unit =
    messages.add(String(data))
    println(s"Scala received ${data.length} bytes from Nats")

  @Subject(value = "product", queue = "product-queue")
  def receiveByQueue2(data: Array[Byte]): Unit =
    messages.add(String(data))
    println(s"Scala received ${data.length} bytes from Nats")
// end::clazz[]
