package io.micronaut.nats.docs

import io.micronaut.nats.testcontainers.Nats
import io.micronaut.test.support.TestPropertyProvider

/** Connects the application of a test to the NATS test container. */
trait NatsTest extends TestPropertyProvider:

  override def getProperties: java.util.Map[String, String] = Nats.getProperties
