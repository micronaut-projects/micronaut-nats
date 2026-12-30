package io.micronaut.nats.docs.jetstream.os

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.nats.jetstream.annotation.ObjectStore
import jakarta.inject.Singleton

import java.io.{InputStream, OutputStream}
// end::imports[]

@Requires(property = "spec.name", value = "ObjectStoreTest")
// tag::clazz[]
@Singleton
class ObjectStoreHolder(@ObjectStore("examplebucket") store: io.nats.client.ObjectStore): // <1>

  def put(key: String, inputStream: InputStream): Unit =
    store.put(key, inputStream)

  def get(key: String, outputStream: OutputStream): Unit =
    store.get(key, outputStream)
// end::clazz[]
