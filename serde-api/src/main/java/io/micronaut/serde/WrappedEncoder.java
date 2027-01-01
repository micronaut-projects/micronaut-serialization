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
package io.micronaut.serde;

import io.micronaut.core.annotation.Internal;

/**
 * Encoder wrapper that exposes the wrapped encoder for backend-specific integrations.
 *
 * @author Denis Stepanov
 * @since 3.1
 */
@Internal
public interface WrappedEncoder extends Encoder {

    /**
     * Returns the wrapped encoder.
     *
     * @return The wrapped encoder
     */
    Encoder wrappedEncoder();

    /**
     * A wrapper writes through the wrapped encoder, so it answers what that encoder answers.
     *
     * @return Whether a whole floating-point value can be written as an integer
     * @since 3.3.0
     */
    @Override
    default boolean allowsWholeFloatsAsIntegers() {
        return wrappedEncoder().allowsWholeFloatsAsIntegers();
    }

    /**
     * Unwrap all nested encoder wrappers.
     *
     * @param encoder The encoder
     * @return The unwrapped encoder
     */
    static Encoder unwrap(Encoder encoder) {
        while (encoder instanceof WrappedEncoder wrappedEncoder) {
            encoder = wrappedEncoder.wrappedEncoder();
        }
        return encoder;
    }
}
