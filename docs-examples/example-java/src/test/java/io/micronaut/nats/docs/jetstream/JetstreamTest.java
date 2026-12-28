package io.micronaut.nats.docs.jetstream;

import io.micronaut.context.annotation.Property;
import io.micronaut.nats.testcontainers.Nats;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import io.nats.client.JetStreamManagement;
import io.nats.client.PublishOptions;
import io.nats.client.api.PublishAck;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;

@MicronautTest
@Property(name = "spec.name", value = "JetstreamTest")
@Property(name = "nats.default.jetstream.streams.events.consumers.order-processor.ack-wait", value = "30s")
@Property(name = "nats.default.jetstream.streams.myevents.consumers.order-listener.ack-wait", value = "30s")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class JetstreamTest implements TestPropertyProvider {

    @Test
    void simplePublisher(ProductClient productClient, ProductListener productListener, OrderListener orderListener,
                         JetStreamManagement jsm) {

        // tag::producer[]
        PublishAck pa = productClient.send("myevents.one", "ghi".getBytes(StandardCharsets.UTF_8),
            PublishOptions.builder()
                .messageId("id00001")
                .expectedStream("myevents")
                .build());
        productClient.send("myevents.two", "jkl".getBytes(StandardCharsets.UTF_8),
            PublishOptions.builder()
                .messageId("id00002")
                .expectedStream("myevents")
                .expectedLastMsgId("id00001")
                .expectedLastSequence(pa.getSeqno())
                .build());
        // end::producer[]


        await().atMost(60, SECONDS).until(() ->
            productListener.messageLengths.size() == 2 &&
                orderListener.orders.size() == 2 &&
                jsm.getStreamInfo("myevents").getStreamState().getMsgCount() == 2
        );
    }

    @Test
    void pullConsumer(ProductClient productClient, PullConsumerHelper pullConsumerHelper,
                      ConsumerContextHelper consumerContextHelper) throws Exception {
        PublishAck pa = productClient.send("events.three", "ghi".getBytes(StandardCharsets.UTF_8),
            PublishOptions.builder()
                .messageId("id00001")
                .expectedStream("events")
                .build());
        productClient.send("events.four", "jkl".getBytes(StandardCharsets.UTF_8),
            PublishOptions.builder()
                .messageId("id00002")
                .expectedStream("events")
                .expectedLastMsgId("id00001")
                .expectedLastSequence(pa.getSeqno())
                .build());

        await().atMost(60, SECONDS).until(() ->
            pullConsumerHelper.pullMessages().size() == 2
        );
        assertEquals(2, consumerContextHelper.fetchMessages().size());
    }

    @Override
    public Map<String, String> getProperties() {
        return Nats.getProperties();
    }
}
