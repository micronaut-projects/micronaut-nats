from micronaut.context.annotation import Requires
# tag::imports[]
from jakarta.inject import Singleton
from micronaut.nats.jetstream.annotation import ObjectStoreListener
from io.nats.client.api import ObjectInfo, ObjectStoreWatchOption
# end::imports[]


@Requires(property="spec.name", value="ObjectStoreTest")
# tag::clazz[]
@Singleton
class UploadListener:

    def __init__(self):
        self.uploads: list[str] = []

    @ObjectStoreListener(bucket="examplebucket", options=[ObjectStoreWatchOption.IGNORE_DELETE])  # <1>
    def on_upload(self, info: ObjectInfo) -> None:  # <2>
        self.uploads.append(info.getObjectName())
# end::clazz[]
