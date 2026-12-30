package io.micronaut.nats.docs.jetstream

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.nats.client.{JetStreamManagement, PublishOptions}
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{Test, TestInstance}

import java.util.concurrent.TimeUnit.SECONDS

@MicronautTest
@Property(name = "spec.name", value = "JetstreamTest")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JetstreamTest extends NatsTest:

  @Test
  def simplePublisher(productClient: ProductClient, productListener: ProductListener, jsm: JetStreamManagement): Unit =
    // tag::producer[]
    val publishAck = productClient.send("myevents.one", "ghi".getBytes,
      PublishOptions.builder()
        .messageId("id00001")
        .expectedStream("myevents")
        .build())

    productClient.send("myevents.two", "jkl".getBytes,
      PublishOptions.builder()
        .messageId("id00002")
        .expectedStream("myevents")
        .expectedLastMsgId("id00001")
        .expectedLastSequence(publishAck.getSeqno)
        .build())
    // end::producer[]

    await().atMost(60, SECONDS).until(() => productListener.messages == java.util.List.of("ghi", "jkl"))
    assertEquals(2, jsm.getStreamInfo("myevents").getStreamState.getMsgCount)

  @Test
  def pullConsumer(productClient: ProductClient, pullConsumerHelper: PullConsumerHelper): Unit =
    val publishAck = productClient.send("events.three", "ghi".getBytes,
      PublishOptions.builder()
        .messageId("id00001")
        .expectedStream("events")
        .build())

    productClient.send("events.four", "jkl".getBytes,
      PublishOptions.builder()
        .messageId("id00002")
        .expectedStream("events")
        .expectedLastMsgId("id00001")
        .expectedLastSequence(publishAck.getSeqno)
        .build())

    val messages = pullConsumerHelper.pullMessages()
    assertEquals(Seq("ghi", "jkl"), messages.map(message => String(message.getData)))
