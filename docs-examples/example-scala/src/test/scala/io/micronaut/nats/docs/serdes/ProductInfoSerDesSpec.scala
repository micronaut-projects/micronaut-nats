package io.micronaut.nats.docs.serdes

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.{Test, TestInstance}

import java.util.concurrent.TimeUnit.SECONDS
import scala.jdk.CollectionConverters.*

@MicronautTest
@Property(name = "spec.name", value = "ProductInfoSerDesSpec")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProductInfoSerDesSpec extends NatsTest:

  @Test
  def testUsingACustomSerDes(productClient: ProductClient, productListener: ProductListener): Unit =
    // tag::producer[]
    productClient.send(ProductInfo(Some("small"), 10L, true))
    productClient.send(ProductInfo(Some("medium"), 20L, true))
    productClient.send(ProductInfo(None, 30L, false))
    // end::producer[]

    val expected = Set(
      ProductInfo(Some("small"), 10L, true),
      ProductInfo(Some("medium"), 20L, true),
      ProductInfo(None, 30L, false)
    )
    await().atMost(60, SECONDS).until(() => productListener.messages.asScala.toSet == expected)
