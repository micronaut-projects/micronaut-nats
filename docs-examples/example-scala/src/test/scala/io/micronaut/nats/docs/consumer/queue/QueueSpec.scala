package io.micronaut.nats.docs.consumer.queue

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.{Test, TestInstance}

import java.util.concurrent.TimeUnit.SECONDS

@MicronautTest
@Property(name = "spec.name", value = "QueueSpec")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class QueueSpec extends NatsTest:

  @Test
  def testProductClientAndListener(productClient: ProductClient, productListener: ProductListener): Unit =
    // tag::producer[]
    productClient.send("queue-test".getBytes)
    // end::producer[]

    await().atMost(60, SECONDS).until(() => productListener.messages == java.util.List.of("queue-test"))
