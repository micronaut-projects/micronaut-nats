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
package io.micronaut.nats.jetstream.intercept;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;

/**
 * The waits of the listeners for the stages they returned. With {@code use-dispatcher-with-executor}, stopping a
 * watch does not interrupt a waiting listener, so the waits have to be released. A stage only ever references the
 * outcome of its own wait, so a stage that never completes keeps no listener reachable.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
final class StageWaits {

    private final Set<CompletableFuture<Boolean>> waiting = ConcurrentHashMap.newKeySet();

    private volatile boolean released;

    /**
     * Waits until the stage completes or the waits are released. The stage itself is left as it is.
     *
     * @param stage The stage
     * @throws InterruptedException If the thread is interrupted or the waits are released
     * @throws Throwable            The failure of the stage
     */
    void await(CompletionStage<?> stage) throws Throwable {
        CompletableFuture<Boolean> completed = completionOf(stage);
        waiting.add(completed);
        try {
            if (released) {
                completed.complete(false);
            }
            if (!completed.get()) {
                Thread.interrupted();
                throw new InterruptedException("The watch was closed while waiting for the CompletionStage");
            }
        } catch (ExecutionException e) {
            throw e.getCause();
        } finally {
            waiting.remove(completed);
        }
    }

    /**
     * Ends the current waits, and every wait that begins afterwards for a stage that has not completed.
     */
    void release() {
        released = true;
        waiting.forEach(completed -> completed.complete(false));
    }

    private static CompletableFuture<Boolean> completionOf(CompletionStage<?> stage) {
        CompletableFuture<Boolean> completed = new CompletableFuture<>();
        stage.whenComplete((value, failure) -> {
            if (failure == null) {
                completed.complete(true);
            } else {
                completed.completeExceptionally(failure);
            }
        });
        return completed;
    }

}
