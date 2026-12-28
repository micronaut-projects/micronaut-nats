package io.micronaut.nats.docs.jetstream.kv

import io.micronaut.context.annotation.Requires

import java.util.concurrent.CopyOnWriteArrayList

// tag::imports[]
import io.micronaut.messaging.annotation.MessageBody
import io.micronaut.nats.jetstream.annotation.Key
import io.micronaut.nats.jetstream.annotation.KeyValueListener
import io.micronaut.nats.jetstream.annotation.Revision
import io.nats.client.api.KeyValueOperation
import jakarta.inject.Singleton
// end::imports[]

@Requires(property = "spec.name", value = "KeyValueSpec")
// tag::clazz[]
@Singleton
class ConfigListener {

    val updates: MutableList<String> = CopyOnWriteArrayList()
    val changes: MutableList<String> = CopyOnWriteArrayList()

    @KeyValueListener(bucket = "examplebucket", keys = ["config.>"]) // <1>
    fun onUpdate(@MessageBody value: String, @Key key: String, @Revision revision: Long) { // <2>
        updates.add("$key=$value")
        println("Kotlin received revision $revision of $key")
    }

    @KeyValueListener(bucket = "examplebucket", keys = ["config.>"])
    fun onChange(value: String?, @Key key: String, operation: KeyValueOperation) { // <3>
        changes.add("$operation $key $value")
    }
}
// end::clazz[]
