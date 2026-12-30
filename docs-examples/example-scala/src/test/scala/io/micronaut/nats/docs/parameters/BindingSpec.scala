package io.micronaut.nats.docs.parameters

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.{Test, TestInstance}

import java.util.concurrent.TimeUnit.SECONDS
import scala.jdk.CollectionConverters.*

@MicronautTest
@Property(name = "spec.name", value = "BindingSpec")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BindingSpec extends NatsTest:

  @Test
  def testDynamicBinding(productClient: ProductClient, productListener: ProductListener): Unit =
    // tag::producer[]
    productClient.send("message body".getBytes)
    productClient.send("product", "message body2".getBytes)
    // end::producer[]

    await().atMost(60, SECONDS).until(() => productListener.messageLengths.asScala.toSet == Set(12, 13))
