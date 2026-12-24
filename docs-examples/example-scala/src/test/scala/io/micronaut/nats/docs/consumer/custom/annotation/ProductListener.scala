package io.micronaut.nats.docs.consumer.custom.annotation

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsListener, Subject}

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "SIDSpec")
// tag::clazz[]
@NatsListener
class ProductListener:

  val messages = CopyOnWriteArrayList[String]()

  @Subject("product")
  def receive(data: Array[Byte], @SID sid: String): Unit = // <1>
    messages.add(sid)
// end::clazz[]
