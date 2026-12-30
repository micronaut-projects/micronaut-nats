package io.micronaut.nats.docs.jetstream.kv

import io.micronaut.context.annotation.Property
import io.micronaut.nats.docs.NatsTest
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.{Test, TestInstance}

@MicronautTest
@Property(name = "spec.name", value = "KeyValueTest")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KeyValueTest extends NatsTest:

  @Test
  def simpleTest(keyValueStoreHolder: KeyValueStoreHolder): Unit =
    keyValueStoreHolder.put("test", "myvalue")

    assertEquals(Some("myvalue"), keyValueStoreHolder.get("test"))
