package io.micronaut.nats.docs.jetstream.kv

import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Requires
import io.micronaut.nats.jetstream.annotation.KeyValueListener
import io.micronaut.nats.testcontainers.Nats
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.delay
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds

@MicronautTest
@Property(name = "spec.name", value = "KeyValueSpec")
class KeyValueSpec : BehaviorSpec(), TestPropertyProvider {

    @Inject
    lateinit var holder: KeyValueStoreHolder

    @Inject
    lateinit var configListener: ConfigListener

    @Inject
    lateinit var suspendingListener: SuspendingKeyValueListener

    init {
        given("A key value store holder") {
            `when`("A key is put into the store") {
                holder.put("test", "myvalue")

                then("The key is stored with its value") {
                    holder.store.get("test").valueAsString shouldBe "myvalue"
                }
            }

            `when`("A watched key is put and deleted") {
                holder.put("config.color", "blue")
                holder.store.delete("config.color")

                then("The listener receives the update and the delete") {
                    eventually(10.seconds) {
                        configListener.updates shouldBe listOf("config.color=blue")
                        configListener.changes shouldBe listOf("PUT config.color blue", "DELETE config.color null")
                    }
                }
            }

            `when`("Keys of a suspend listener are put") {
                holder.put("suspend.one", "one")
                holder.put("suspend.two", "two")

                then("The listener is waited for before it receives the next entry") {
                    eventually(10.seconds) {
                        suspendingListener.events shouldBe listOf("one started", "one finished", "two started", "two finished")
                    }
                }
            }
        }
    }

    override fun getProperties(): Map<String, String> = Nats.getProperties()
}

@Requires(property = "spec.name", value = "KeyValueSpec")
@Singleton
class SuspendingKeyValueListener {

    val events: MutableList<String> = CopyOnWriteArrayList()

    @KeyValueListener(bucket = "examplebucket", keys = ["suspend.>"])
    suspend fun onValue(value: String) {
        events.add("$value started")
        delay(200)
        events.add("$value finished")
    }
}
