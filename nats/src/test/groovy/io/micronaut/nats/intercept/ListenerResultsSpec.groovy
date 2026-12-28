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
package io.micronaut.nats.intercept

import io.micronaut.core.convert.ConversionService
import io.micronaut.core.type.Argument
import io.micronaut.core.type.ReturnType
import org.reactivestreams.Publisher
import reactor.core.publisher.Flux
import spock.lang.Specification

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

class ListenerResultsSpec extends Specification {

    void "a value that is no stage is the result"() {
        expect:
        ListenerResults.await(value, ConversionService.SHARED) == value

        where:
        value << [null, "done"]
    }

    void "a listener fails with what its stage failed with"() {
        when:
        ListenerResults.await(CompletableFuture.failedFuture(failure), ConversionService.SHARED)

        then:
        Throwable thrown = thrown(Throwable)
        thrown.is(failure)

        where:
        failure << [new IOException("exception"), new AssertionError((Object) "error"), new InterruptedException("of the listener")]
    }

    void "a consumer that is stopped does not wait for its listener any longer"() {
        given:
        Thread.currentThread().interrupt()

        when:
        ListenerResults.await(new CompletableFuture<String>(), ConversionService.SHARED)

        then:
        thrown(ListenerResults.StoppedException)

        cleanup:
        Thread.interrupted()
    }

    void "a consumer that is stopped cancels the publisher it waits for"() {
        given:
        boolean cancelled = false
        Flux<String> endless = Flux.<String> never().doOnCancel { cancelled = true }
        Thread.currentThread().interrupt()

        when:
        ListenerResults.await(endless, ConversionService.SHARED)

        then:
        thrown(ListenerResults.StoppedException)
        cancelled

        cleanup:
        Thread.interrupted()
    }

    void "the result of a listener that is not asynchronous is what it returns"() {
        expect:
        ListenerResults.resultType(ReturnType.of(String)).type == String
    }

    void "the result is what #type.simpleName completes with"() {
        when:
        Argument<?> result = ListenerResults.resultType(ReturnType.of(type))

        then:
        result?.type == expected
        result?.typeParameters*.type == parameters

        where:
        type       || expected | parameters
        Text       || String   | []
        SubText    || String   | []
        Numbers    || List     | [Number]
        Untyped    || null     | null
        ArrayOfAny || null     | null
        Names      || String   | []
    }

    /** The type variable is not what the publisher emits. */
    static interface Names<T> extends Publisher<String> {
    }

    static interface Text extends CompletionStage<String> {
    }

    static interface SubText extends Serializable, Text {
    }

    static class Numbers extends CompletableFuture<List<? extends Number>> {
    }

    static class Untyped extends CompletableFuture {
    }

    static class ArrayOfAny extends CompletableFuture<List<String>[]> {
    }
}
