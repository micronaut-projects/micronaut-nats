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
package io.micronaut.nats.connect;

import io.micronaut.core.annotation.Internal;
import io.nats.client.Options;

import java.util.Properties;
import java.util.function.Supplier;

/**
 * An options builder that knows whether it was given a token. The options tell it only by calling the token supplier,
 * which may supply a token once.
 *
 * @author Joachim Grimm
 * @since 5.2.0
 */
@Internal
final class TokenTrackingBuilder extends Options.Builder {

    private boolean token;

    TokenTrackingBuilder() {
    }

    private TokenTrackingBuilder(Options options, boolean token) {
        super(options);
        this.token = token;
    }

    /**
     * @return An independent builder with the same options, which knows the same about the token
     */
    TokenTrackingBuilder copy() {
        return new TokenTrackingBuilder(build(), token);
    }

    /**
     * @return Whether a token or a token supplier is set
     */
    boolean hasToken() {
        return token;
    }

    @Override
    public Options.Builder properties(Properties props) {
        super.properties(props);
        token |= Options.getPropertyValue(props, Options.PROP_TOKEN) != null
            || Options.getPropertyValue(props, Options.PROP_TOKEN_SUPPLIER) != null;
        return this;
    }

    @Override
    @SuppressWarnings("deprecation")
    public Options.Builder token(String token) {
        this.token = token != null && !token.isEmpty();
        return super.token(token);
    }

    @Override
    public Options.Builder token(char[] token) {
        this.token = token != null && token.length > 0;
        return super.token(token);
    }

    @Override
    public Options.Builder tokenSupplier(Supplier<char[]> tokenSupplier) {
        this.token = tokenSupplier != null;
        return super.tokenSupplier(tokenSupplier);
    }
}
