package io.micronaut.nats.docs.jetstream.os

import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldNotBe
import io.micronaut.context.annotation.Property
import io.micronaut.nats.testcontainers.Nats
import io.micronaut.test.extensions.kotest5.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import jakarta.inject.Inject
import kotlin.time.Duration.Companion.seconds

@MicronautTest
@Property(name = "spec.name", value = "ObjectStoreSpec")
class ObjectStoreSpec : BehaviorSpec(), TestPropertyProvider {

    @Inject
    lateinit var holder: ObjectStoreHolder

    @Inject
    lateinit var uploadListener: UploadListener

    init {
        given("An object store holder") {
            `when`("An object is put into the store") {
                holder.put("test", "myvalue".byteInputStream())

                then("The object info is retrievable") {
                    holder.store.getInfo("test") shouldNotBe null
                }
            }

            `when`("An object is uploaded to a watched store") {
                holder.put("upload.txt", "content".byteInputStream())

                then("The listener receives it") {
                    eventually(10.seconds) {
                        uploadListener.uploads shouldContain "upload.txt"
                    }
                }
            }
        }
    }

    override fun getProperties(): Map<String, String> = Nats.getProperties()
}
