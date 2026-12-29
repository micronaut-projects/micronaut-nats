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
package io.micronaut.nats.jetstream.bind;

import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.bind.annotation.Bindable;
import io.micronaut.core.serialize.exceptions.SerializationException;
import io.micronaut.core.type.Argument;
import io.micronaut.messaging.Acknowledgement;
import io.micronaut.messaging.annotation.MessageBody;
import io.micronaut.nats.jetstream.annotation.Key;
import io.micronaut.nats.jetstream.annotation.Revision;
import io.micronaut.nats.serdes.NatsMessageSerDes;
import io.micronaut.nats.serdes.NatsMessageSerDesRegistry;
import io.nats.client.Connection;
import io.nats.client.Message;
import io.nats.client.Subscription;
import io.nats.client.api.KeyValueEntry;
import io.nats.client.api.KeyValueOperation;
import io.nats.client.api.ObjectInfo;
import io.nats.client.impl.Headers;
import io.nats.client.impl.NatsMessage;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Binds a key value entry to the arguments of a listener method. Each argument is resolved once, when the binder is
 * created.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
public final class KeyValueEntryBinder {

    private static final List<Class<?>> UNSUPPORTED_VALUE_TYPES = List.of(Message.class, Headers.class,
        Connection.class, Subscription.class, Acknowledgement.class, KeyValueEntry.class,
        ObjectInfo.class);

    private final List<Function<KeyValueEntry, @Nullable Object>> parameters;

    private final @Nullable Argument<?> value;

    private KeyValueEntryBinder(List<Function<KeyValueEntry, @Nullable Object>> parameters, @Nullable Argument<?> value) {
        this.parameters = parameters;
        this.value = value;
    }

    /**
     * @param arguments The arguments of the listener method
     * @param registry  The serializers that read the value
     * @return The binder
     * @throws IllegalArgumentException If an argument cannot be bound
     */
    public static KeyValueEntryBinder of(Argument<?>[] arguments, NatsMessageSerDesRegistry registry) {
        List<Function<KeyValueEntry, @Nullable Object>> parameters = new ArrayList<>(arguments.length);
        Argument<?> value = null;
        for (Argument<?> argument : arguments) {
            Function<KeyValueEntry, @Nullable Object> parameter = entryProperty(argument);
            if (parameter == null) {
                if (value != null) {
                    throw invalid(argument, "only one parameter can receive the value, '" + value.getName() + "' already does");
                }
                value = argument;
                parameter = value(argument, registry);
            }
            parameters.add(parameter);
        }
        return new KeyValueEntryBinder(parameters, value);
    }

    /**
     * @return Whether a parameter receives the value
     */
    public boolean bindsValue() {
        return value != null;
    }

    /**
     * @param entry The entry
     * @return Whether the method is to be called for the entry, which it is not for a delete or purge if the value
     * parameter is not nullable
     */
    public boolean accepts(KeyValueEntry entry) {
        return value == null || isNullable(value) || entry.getOperation() == KeyValueOperation.PUT;
    }

    /**
     * @param entry The entry
     * @return The arguments of the method
     */
    public @Nullable Object[] bind(KeyValueEntry entry) {
        @Nullable Object[] arguments = new Object[parameters.size()];
        for (int i = 0; i < arguments.length; i++) {
            arguments[i] = parameters.get(i).apply(entry);
        }
        return arguments;
    }

    private static @Nullable Function<KeyValueEntry, @Nullable Object> entryProperty(Argument<?> argument) {
        AnnotationMetadata metadata = argument.getAnnotationMetadata();
        Class<?> type = argument.getType();
        if (metadata.hasAnnotation(Key.class)) {
            if (type != String.class) {
                throw invalid(argument, "@Key must be a String");
            }
            return KeyValueEntry::getKey;
        }
        if (metadata.hasAnnotation(Revision.class)) {
            if (type != long.class && type != Long.class) {
                throw invalid(argument, "@Revision must be a long or a Long");
            }
            return KeyValueEntry::getRevision;
        }
        if (metadata.hasAnnotation(MessageBody.class)) {
            return null;
        }
        if (metadata.hasStereotype(Bindable.class)) {
            throw invalid(argument, "its binding annotation is not supported by a @KeyValueListener");
        }
        if (type == KeyValueEntry.class) {
            return entry -> entry;
        }
        if (type == KeyValueOperation.class) {
            return KeyValueEntry::getOperation;
        }
        return null;
    }

    private static <T> Function<KeyValueEntry, @Nullable Object> value(Argument<T> argument,
        NatsMessageSerDesRegistry registry) {
        Class<T> type = argument.getType();
        if (UNSUPPORTED_VALUE_TYPES.stream().anyMatch(unsupported -> unsupported.isAssignableFrom(type))) {
            throw invalid(argument, "a " + type.getSimpleName() + " cannot be the value of a key");
        }
        NatsMessageSerDes<T> serDes = registry.findSerdes(argument)
            .orElseThrow(() -> invalid(argument, "no serializer supports " + type.getName()));
        boolean nullable = isNullable(argument);
        return entry -> {
            if (entry.getOperation() != KeyValueOperation.PUT) {
                return null;
            }
            T result = serDes.deserialize(asMessage(entry), argument);
            if (result == null && !nullable) {
                throw new SerializationException("The value of the key '" + entry.getKey()
                    + "' is empty, but the parameter '" + argument.getName() + "' is not nullable");
            }
            return result;
        };
    }

    private static boolean isNullable(Argument<?> argument) {
        return argument.isNullable() && !argument.isPrimitive();
    }

    private static Message asMessage(KeyValueEntry entry) {
        return NatsMessage.builder()
            .subject("$KV." + entry.getBucket() + "." + entry.getKey())
            .data(entry.getValue())
            .build();
    }

    private static IllegalArgumentException invalid(Argument<?> argument, String problem) {
        return new IllegalArgumentException("parameter '" + argument.getName() + "': " + problem);
    }

}
