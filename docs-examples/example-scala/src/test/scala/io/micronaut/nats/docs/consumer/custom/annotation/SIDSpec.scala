package io.micronaut.nats.docs.consumer.custom.annotation

import io.micronaut.context.annotation.Property
import io.micronaut.core.convert.{ArgumentConversionContext, ConversionContext}
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.nats.client.Connection
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{Test, TestInstance}

import java.time.Duration
import java.util.concurrent.TimeUnit.SECONDS

import scala.jdk.CollectionConverters.*

@MicronautTest
@Property(name = "spec.name", value = "SIDSpec")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SIDSpec extends NatsTest:

  @Test
  def testUsingACustomAnnotationBinder(productClient: ProductClient, productListener: ProductListener): Unit =
    // tag::producer[]
    productClient.send("body".getBytes)
    productClient.send("body2".getBytes)
    productClient.send("body3".getBytes)
    // end::producer[]

    await().atMost(60, SECONDS).until(() => productListener.messages.size == 3)
    // one subscription received all three messages, so the listener was given its id and not their bodies
    assertEquals(1, productListener.messages.asScala.toSet.size)

  @Test
  def theBinderReadsTheSubscriptionId(connection: Connection, binder: SIDAnnotationBinder): Unit =
    val subscription = connection.subscribe("sid-binder")
    try
      connection.publish("sid-binder", "body".getBytes)
      val message = subscription.nextMessage(Duration.ofSeconds(60))
      val context = ConversionContext.of(classOf[String]).asInstanceOf[ArgumentConversionContext[Object]]
      assertEquals(message.getSID, binder.bind(context, message).getValue.get)
    finally subscription.unsubscribe()
