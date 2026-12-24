package io.micronaut.nats.docs.serdes

import io.micronaut.context.annotation.Property
import io.micronaut.core.`type`.Argument
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.nats.client.impl.NatsMessage
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.{assertEquals, assertNull, assertThrows}
import org.junit.jupiter.api.{Test, TestInstance}

import java.nio.charset.StandardCharsets.UTF_8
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

  @Test
  def testUsesTheFormatOfTheOtherLanguages(serDes: ProductInfoSerDes): Unit =
    val bodies = Map("small|10|true" -> Some("small"), "null|10|true" -> None, "|10|true" -> Some(""))
    for (body, size) <- bodies do
      val productInfo = ProductInfo(size, 10L, true)
      assertEquals(body, String(serDes.serialize(productInfo), UTF_8))
      assertEquals(productInfo, deserialize(serDes, body))

  @Test
  def testRejectsSizesTheFormatCannotRepresent(serDes: ProductInfoSerDes): Unit =
    for size <- List("null", "a|b") do
      assertThrows(classOf[IllegalArgumentException], () => serDes.serialize(ProductInfo(Some(size), 10L, true)))

  @Test
  def testRejectsAFourthField(serDes: ProductInfoSerDes): Unit =
    assertNull(deserialize(serDes, "small|10|true|"))

  private def deserialize(serDes: ProductInfoSerDes, body: String): ProductInfo =
    val message = NatsMessage.builder().subject("product").data(body, UTF_8).build()
    serDes.deserialize(message, Argument.of(classOf[ProductInfo]))
