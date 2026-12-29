/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.nats.jetstream;

import io.micronaut.core.annotation.Internal;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.OrderedConsumerConfiguration;
import org.jspecify.annotations.Nullable;

/**
 * A consumer declared by the configuration or by a {@link ConsumerConfiguration} bean.
 *
 * @param stream         The name of the stream
 * @param name           The name of the consumer
 * @param createOrUpdate Whether the consumer is created or updated at startup
 * @param configuration  The configuration of the consumer
 * @param ordered        The configuration of an ordered consumer, {@code null} for a durable one
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
record DeclaredConsumer(String stream,
                        String name,
                        boolean createOrUpdate,
                        ConsumerConfiguration configuration,
                        @Nullable OrderedConsumerConfiguration ordered) {

    boolean isOrdered() {
        return ordered != null;
    }

    boolean isManaged() {
        return createOrUpdate && !isOrdered();
    }
}
