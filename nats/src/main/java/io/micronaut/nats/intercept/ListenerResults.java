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
package io.micronaut.nats.intercept;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.core.type.ReturnType;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;

/**
 * The results of listener methods, which an asynchronous one returns as a {@link CompletionStage}.
 *
 * @since 5.2.0
 */
@Internal
public final class ListenerResults {

    private ListenerResults() {
    }

    /**
     * Waits for the result of an asynchronous listener on the current thread, the one that delivered the message, so
     * that the next message is delivered, and this one acknowledged, only once the listener is done.
     *
     * @param returnedValue The value that the listener returned
     * @return What its stage completed with, or the value itself if it is not a stage
     * @throws Exception The failure of the listener, or a {@link StoppedException} if the consumer was stopped
     */
    @SuppressWarnings("java:S112") // the listener can fail with any exception
    public static @Nullable Object await(@Nullable Object returnedValue) throws Exception {
        if (!(returnedValue instanceof CompletionStage<?> stage)) {
            return returnedValue;
        }
        try {
            return stage.toCompletableFuture().get();
        } catch (InterruptedException e) {
            throw new StoppedException();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            throw cause instanceof Exception exception ? exception : e;
        }
    }

    /**
     * @param returnType The return type of a listener
     * @return The type of its result, which for an asynchronous one is what the stage completes with, or {@code null}
     * if the return type doesn't tell: a subtype of {@link CompletionStage} can have type variables of its own
     */
    public static @Nullable Argument<?> resultType(ReturnType<?> returnType) {
        if (!returnType.isAsync()) {
            return returnType.asArgument();
        }
        Class<?> type = returnType.getType();
        if (type == CompletionStage.class || type == CompletableFuture.class) {
            return returnType.getFirstTypeVariable().orElse(null);
        }
        return null;
    }

    /**
     * The consumer was stopped while it waited for a listener. A listener can fail with an
     * {@link InterruptedException} of its own, which is a failure like any other.
     */
    public static final class StoppedException extends InterruptedException {

        StoppedException() {
            super("The consumer was stopped before the listener was done");
        }
    }
}
