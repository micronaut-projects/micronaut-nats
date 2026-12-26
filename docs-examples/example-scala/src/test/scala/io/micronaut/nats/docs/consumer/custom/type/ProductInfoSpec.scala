package io.micronaut.nats.docs.consumer.custom.`type`

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.{Test, TestInstance}

import java.util.concurrent.TimeUnit.SECONDS
import scala.jdk.CollectionConverters.*

@MicronautTest
@Property(name = "spec.name", value = "ProductInfoSpec")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProductInfoSpec extends NatsTest:

  @Test
  def testUsingACustomTypeBinder(productClient: ProductClient, productListener: ProductListener): Unit =
    // tag::producer[]
    productClient.send("body".getBytes)
    productClient.send("medium", 20L, "body2".getBytes)
    productClient.send(null, 30L, "body3".getBytes)
    // end::producer[]

    // A null header value is not sent
    val expected = Set(
      ProductInfo(Some("small"), 10L, true),
      ProductInfo(Some("medium"), 20L, true),
      ProductInfo(None, 30L, true)
    )
    await().atMost(60, SECONDS).until(() => productListener.messages.asScala.toSet == expected)
