package io.micronaut.nats.docs.headers

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.nats.client.impl.Headers
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.{Test, TestInstance}

import java.util.concurrent.TimeUnit.SECONDS
import scala.jdk.CollectionConverters.*

@MicronautTest
@Property(name = "spec.name", value = "HeadersSpec")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HeadersSpec extends NatsTest:

  @Test
  def testPublishingAndReceivingHeaders(productClient: ProductClient, productListener: ProductListener): Unit =
    // tag::producer[]
    productClient.send("body".getBytes)
    productClient.send("medium", 20L, "body2".getBytes)
    productClient.send(null, 30L, "body3".getBytes)

    val headers = Headers()
    headers.put("productSize", "large")
    headers.put("x-product-count", "40")
    productClient.send("body4".getBytes, headers)

    productClient.send("body5".getBytes, java.util.List.of("xtra-small", "xtra-large"))
    // end::producer[]

    val expected = Set(
      "true|10|small", "true|20|medium", "true|30|null", "true|40|large", "true|20|xtra-small", "true|20|xtra-large")
    await().atMost(60, SECONDS).until(() => productListener.messageProperties.asScala.toSet == expected)
