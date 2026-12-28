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
import kotlin.ResultKt;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.Dispatchers;

import java.util.concurrent.CompletableFuture;

/**
 * The continuation that a {@code suspend} listener is called with, which completes a future with its result.
 *
 * @since 5.2.0
 */
@Internal
final class ListenerContinuation implements Continuation<Object> {

    private static final CoroutineContext CONTEXT = defaultContext();

    private final CompletableFuture<Object> future;

    ListenerContinuation(CompletableFuture<Object> future) {
        this.future = future;
    }

    @Override
    public CoroutineContext getContext() {
        return CONTEXT;
    }

    @Override
    @SuppressWarnings("java:S1181") // the listener can fail with any throwable
    public void resumeWith(Object result) {
        try {
            ResultKt.throwOnFailure(result);
            future.complete(result);
        } catch (Throwable t) {
            future.completeExceptionally(t);
        }
    }

    private static CoroutineContext defaultContext() {
        try {
            return Dispatchers.getDefault();
        } catch (NoClassDefFoundError e) {
            return EmptyCoroutineContext.INSTANCE;
        }
    }
}
