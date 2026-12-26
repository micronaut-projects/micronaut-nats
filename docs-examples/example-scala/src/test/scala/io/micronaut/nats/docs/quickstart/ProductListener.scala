package io.micronaut.nats.docs.quickstart

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsListener, Subject}

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "QuickstartSpec")
// tag::clazz[]
@NatsListener // <1>
class ProductListener:

  val messages = CopyOnWriteArrayList[String]()

  @Subject("product") // <2>
  def receive(data: Array[Byte]): Unit = // <3>
    messages.add(String(data))
    println(s"Scala received ${data.length} bytes from Nats")
// end::clazz[]
