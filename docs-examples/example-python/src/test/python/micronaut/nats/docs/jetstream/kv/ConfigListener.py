from typing import Annotated

from java.lang import Long
from micronaut.context.annotation import Requires
# tag::imports[]
from jakarta.inject import Singleton
from micronaut.messaging.annotation import MessageBody
from micronaut.nats.jetstream.annotation import Key, KeyValueListener, Revision
from io.nats.client.api import KeyValueOperation
# end::imports[]


@Requires(property="spec.name", value="KeyValueTest")
# tag::clazz[]
@Singleton
class ConfigListener:

    def __init__(self):
        self.updates: list[str] = []
        self.changes: list[str] = []

    @KeyValueListener(bucket="examplebucket", keys=["config.>"])  # <1>
    def on_update(self, value: Annotated[str, MessageBody], key: Annotated[str, Key],
                  revision: Annotated[Long, Revision]) -> None:  # <2>
        self.updates.append(f"{key}={value}")
        print(f"Python received revision {revision} of {key}")

    @KeyValueListener(bucket="examplebucket", keys=["config.>"])
    def on_change(self, value: str | None, key: Annotated[str, Key], operation: KeyValueOperation) -> None:  # <3>
        self.changes.append(f"{operation.name()} {key} {value}")
# end::clazz[]
