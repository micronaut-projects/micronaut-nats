import { Property } from "java:io.micronaut.context.annotation";
import { TaskExecutors } from "java:io.micronaut.scheduling";
import { ExecuteOn } from "java:io.micronaut.scheduling.annotation";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Inject } from "java:jakarta.inject";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { KeyValueStoreHolder } from "./KeyValueStoreHolder";

// the store waits for the server
@ExecuteOn(TaskExecutors.BLOCKING)
@MicronautTest({ environments: ["nats"] })
@Property({ name: "spec.name", value: "KeyValueTest" })
export class KeyValueTest {
    @Inject private readonly holder!: KeyValueStoreHolder;

    @Test
    simpleTest(): void {
        this.holder.put("test", "myvalue");

        Assertions.assertEquals("myvalue", this.holder.store.get("test")!.getValueAsString());
    }
}
