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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ArgumentConversionContext;
import io.micronaut.core.type.Argument;
import io.micronaut.nats.bind.NatsTypeArgumentBinder;
import io.nats.client.Message;
import io.nats.client.impl.NatsJetStreamMetaData;
import jakarta.inject.Singleton;

import java.util.Optional;

/**
 * Binds an argument of type {@link NatsJetStreamMetaData} from the {@link Message}.
 * Messages that are not JetStream messages have no metadata and leave the argument unsatisfied.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Singleton
@Internal
public class NatsJetStreamMetaDataBinder implements NatsTypeArgumentBinder<NatsJetStreamMetaData> {

    @Override
    public Argument<NatsJetStreamMetaData> argumentType() {
        return Argument.of(NatsJetStreamMetaData.class);
    }

    @Override
    public BindingResult<NatsJetStreamMetaData> bind(ArgumentConversionContext<NatsJetStreamMetaData> context, Message source) {
        if (!source.isJetStream()) {
            return BindingResult.empty();
        }
        return () -> Optional.of(source.metaData());
    }
}
