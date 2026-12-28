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

import io.micronaut.core.annotation.Experimental;
import io.nats.client.impl.NatsObjectStoreWatchSubscription;
import org.jspecify.annotations.NonNull;

import java.util.List;
import java.util.Set;

/**
 * A registry for the watches of the {@link io.micronaut.nats.jetstream.annotation.ObjectStoreListener} methods.
 * A subscription that was unsubscribed stays listed.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Experimental
public interface ObjectStoreListenerRegistry {

    /**
     * @return The watched buckets of the default connection
     */
    @NonNull
    Set<String> getBuckets();

    /**
     * @param connectionName The connection name
     * @return The watched buckets of the connection
     */
    @NonNull
    Set<String> getBuckets(@NonNull String connectionName);

    /**
     * @param bucket The bucket name
     * @return The watch subscriptions of the bucket of the default connection
     * @throws IllegalArgumentException If no listener watches the bucket
     */
    @NonNull
    List<NatsObjectStoreWatchSubscription> getSubscriptions(@NonNull String bucket);

    /**
     * @param connectionName The connection name
     * @param bucket         The bucket name
     * @return The watch subscriptions of the bucket of the connection
     * @throws IllegalArgumentException If no listener watches the bucket
     */
    @NonNull
    List<NatsObjectStoreWatchSubscription> getSubscriptions(@NonNull String connectionName, @NonNull String bucket);

}
