package io.micronaut.nats.docs.jetstream.os

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{Test, TestInstance}

import java.io.{ByteArrayInputStream, ByteArrayOutputStream}

@MicronautTest
@Property(name = "spec.name", value = "ObjectStoreTest")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ObjectStoreTest extends NatsTest:

  @Test
  def simpleTest(objectStoreHolder: ObjectStoreHolder): Unit =
    objectStoreHolder.put("test", ByteArrayInputStream("myvalue".getBytes))

    val output = ByteArrayOutputStream()
    objectStoreHolder.get("test", output)
    assertEquals("myvalue", output.toString)
