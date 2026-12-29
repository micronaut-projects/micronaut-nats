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
package io.micronaut.nats.bind;

import io.micronaut.core.annotation.Order;
import io.micronaut.core.convert.ArgumentConversionContext;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.order.Ordered;
import io.micronaut.nats.annotation.Subject;
import io.nats.client.Message;
import jakarta.inject.Singleton;

import java.util.Optional;

/**
 * Binds an argument with the {@link Subject} annotation to the subject of the {@link Message}. The
 * {@link NatsBinderRegistry} keeps the last binder of an annotation, and this one is sorted first, so that a binder of
 * the application for {@link Subject} takes its place.
 *
 * @since 5.2.0
 */
@Singleton
@Order(Ordered.HIGHEST_PRECEDENCE)
final class NatsSubjectBinder implements NatsAnnotatedArgumentBinder<Subject> {

    private final ConversionService conversionService;

    NatsSubjectBinder(ConversionService conversionService) {
        this.conversionService = conversionService;
    }

    @Override
    public Class<Subject> getAnnotationType() {
        return Subject.class;
    }

    @Override
    public BindingResult<Object> bind(ArgumentConversionContext<Object> context, Message message) {
        Optional<Object> subject = conversionService.convert(message.getSubject(), context);
        return () -> subject;
    }
}
