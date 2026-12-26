package io.micronaut.nats.docs.consumer.types

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.{Test, TestInstance}

import java.util.concurrent.TimeUnit.SECONDS
import scala.jdk.CollectionConverters.*

@MicronautTest
@Property(name = "spec.name", value = "TypeBindingSpec")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TypeBindingSpec extends NatsTest:

  @Test
  def testBindingByType(productClient: ProductClient, productListener: ProductListener): Unit =
    // tag::producer[]
    productClient.send("body".getBytes, 20L)
    productClient.send("body2".getBytes, 30L)
    productClient.send("body3".getBytes, 40L)
    // end::producer[]

    val expected = Set(20, 30, 40).map { count =>
      s"subject: [product], maxPayload: [1048576], subscriptionSubject: [product], x-productCount: [$count]"
    }
    await().atMost(60, SECONDS).until(() => productListener.messages.asScala.toSet == expected)
