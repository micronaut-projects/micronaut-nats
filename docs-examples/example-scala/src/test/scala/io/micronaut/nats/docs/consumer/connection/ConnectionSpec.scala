package io.micronaut.nats.docs.consumer.connection

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.{Test, TestInstance}

import java.util.concurrent.TimeUnit.SECONDS

@MicronautTest
@Property(name = "spec.name", value = "ConnectionSpec")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConnectionSpec extends NatsTest:

  override def getProperties: java.util.Map[String, String] =
    java.util.Map.of("nats.product-cluster.addresses", super.getProperties.get("nats.addresses"))

  @Test
  def testProductClientAndListener(productClient: ProductClient, productListener: ProductListener): Unit =
    // tag::producer[]
    productClient.send("connection-test".getBytes)
    // end::producer[]

    await().atMost(60, SECONDS).until(() => productListener.messages == java.util.List.of("connection-test"))
