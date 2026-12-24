package io.micronaut.nats.docs.consumer.queue

import io.micronaut.context.annotation.Property
import io.micronaut.nats.ConsumerRegistry
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{Test, TestInstance}

import java.util.concurrent.TimeUnit.SECONDS

import scala.jdk.CollectionConverters.*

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

  @Test
  def bothListenersJoinTheQueue(consumerRegistry: ConsumerRegistry): Unit =
    val queues = consumerRegistry.getConsumerIds.asScala.toSeq
      .flatMap(id => consumerRegistry.getConsumerSubscription(id).asScala)
      .map(_.getQueueName)
    assertEquals(Seq("product-queue", "product-queue"), queues)
