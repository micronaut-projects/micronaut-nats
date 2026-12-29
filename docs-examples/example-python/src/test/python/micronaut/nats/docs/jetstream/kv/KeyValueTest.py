from time import sleep
from typing import Annotated

from jakarta.inject import Inject
from micronaut.context.annotation import Property
from micronaut.test.extensions.junit5.annotation import MicronautTest
from org.junit.jupiter.api import Test

from .ConfigListener import ConfigListener
from .KeyValueStoreHolder import KeyValueStoreHolder


@Property(name="spec.name", value="KeyValueTest")
@MicronautTest(environments=["nats"])
class KeyValueTest:
    key_value_store_holder: Annotated[KeyValueStoreHolder, Inject]
    config_listener: Annotated[ConfigListener, Inject]

    @Test
    def simple_test(self):
        self.key_value_store_holder.put("test", "myvalue")

        assert self.key_value_store_holder.store.get("test").getValueAsString() == "myvalue"

    @Test
    def listener_test(self):
        self.key_value_store_holder.put("config.color", "blue")
        self.key_value_store_holder.store.delete("config.color")

        updates = ["config.color=blue"]
        changes = ["PUT config.color blue", "DELETE config.color None"]
        for _ in range(100):
            if list(self.config_listener.updates) == updates and list(self.config_listener.changes) == changes:
                break
            sleep(0.1)
        assert list(self.config_listener.updates) == updates
        assert list(self.config_listener.changes) == changes
