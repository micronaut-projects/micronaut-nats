from time import sleep
from typing import Annotated

from jakarta.inject import Inject
from java.io import ByteArrayInputStream
from micronaut.context.annotation import Property
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test

from .ObjectStoreHolder import ObjectStoreHolder
from .UploadListener import UploadListener


@Property(name="spec.name", value="ObjectStoreTest")
@MicronautTest(environments=["nats"])
class ObjectStoreTest:
    object_store_holder: Annotated[ObjectStoreHolder, Inject]
    upload_listener: Annotated[UploadListener, Inject]

    @Test
    def simple_test(self):
        self.object_store_holder.put("test", ByteArrayInputStream("myvalue".encode()))

        assert self.object_store_holder.store.getInfo("test") is not None

    @Test
    def listener_test(self):
        self.object_store_holder.put("upload.txt", ByteArrayInputStream("content".encode()))

        for _ in range(100):
            if "upload.txt" in self.upload_listener.uploads:
                break
            sleep(0.1)
        assert "upload.txt" in self.upload_listener.uploads
