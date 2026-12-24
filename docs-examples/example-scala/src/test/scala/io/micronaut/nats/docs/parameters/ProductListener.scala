package io.micronaut.nats.docs.parameters

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsListener, Subject}

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "BindingSpec")
// tag::clazz[]
@NatsListener
class ProductListener:

  val messageLengths = CopyOnWriteArrayList[Int]()

  @Subject("product") // <1>
  def receive(data: Array[Byte]): Unit =
    messageLengths.add(data.length)
// end::clazz[]
