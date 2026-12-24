package io.micronaut.nats.docs.consumer.types

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.annotation.{NatsListener, Subject}
import io.nats.client.impl.Headers
import io.nats.client.{Connection, Message, Subscription}

import java.util.concurrent.CopyOnWriteArrayList
// end::imports[]

@Requires(property = "spec.name", value = "TypeBindingSpec")
// tag::clazz[]
@NatsListener
class ProductListener:

  val messages = CopyOnWriteArrayList[String]()

  @Subject("product")
  def receive(
    data: Array[Byte],
    message: Message,
    connection: Connection,
    subscription: Subscription,
    headers: Headers // <1>
  ): Unit =
    messages.add(
      s"subject: [${message.getSubject}], maxPayload: [${connection.getMaxPayload}], " +
        s"subscriptionSubject: [${subscription.getSubject}], x-productCount: [${headers.getFirst("x-product-count")}]"
    )
// end::clazz[]
