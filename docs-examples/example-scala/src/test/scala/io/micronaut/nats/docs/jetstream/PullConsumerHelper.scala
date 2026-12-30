package io.micronaut.nats.docs.jetstream

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.jetstream.PullConsumerRegistry
import io.nats.client.api.ConsumerConfiguration
import io.nats.client.{Message, PullSubscribeOptions}
import jakarta.inject.Singleton

import java.time.Duration
import scala.jdk.CollectionConverters.*
// end::imports[]

@Requires(property = "spec.name", value = "JetstreamTest")
// tag::clazz[]
@Singleton
class PullConsumerHelper(pullConsumerRegistry: PullConsumerRegistry): // <1>

  def pullMessages(): Seq[Message] =
    val pullSubscribeOptions = PullSubscribeOptions.builder()
      .stream("events")
      .configuration(ConsumerConfiguration.builder().ackWait(Duration.ofMillis(2500)).build())
      .build()
    val subscription = pullConsumerRegistry.newPullConsumer("events.>", pullSubscribeOptions) // <2>

    try
      val messages = subscription.fetch(2, Duration.ofSeconds(2)).asScala.toSeq // <3>
      messages.foreach(_.ack()) // <4>
      messages
    finally subscription.unsubscribe()
// end::clazz[]
