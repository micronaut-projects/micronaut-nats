package io.micronaut.nats.docs.jetstream.kv

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.jetstream.annotation.KeyValueStore
import io.nats.client.KeyValue
import jakarta.inject.Singleton
// end::imports[]

@Requires(property = "spec.name", value = "KeyValueTest")
// tag::clazz[]
@Singleton
class KeyValueStoreHolder(@KeyValueStore("examplebucket") store: KeyValue): // <1>

  def put(key: String, value: String): Unit =
    store.put(key, value)

  def get(key: String): Option[String] =
    Option(store.get(key)).map(_.getValueAsString)
// end::clazz[]
