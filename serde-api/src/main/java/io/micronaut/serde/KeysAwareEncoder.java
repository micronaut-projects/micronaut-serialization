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
import org.jspecify.annotations.Nullable;

import java.io.IOException;

/**
 * Optional encoder capability for writing object keys from a known key set.
 *
 * @author Denis Stepanov
 * @since 3.1
 */
@Internal
public interface KeysAwareEncoder extends Encoder {

    /**
     * Adapt the encoder to the keys-aware contract.
     *
     * @param encoder The encoder
     * @return A keys-aware encoder
     */
    static KeysAwareEncoder of(Encoder encoder) {
        return KeysAwareSupport.encoder(encoder);
    }

    /**
     * The encoder where it {@link #requiresKeys() has to be given the key set}, and {@code null} where
     * {@link Encoder#encodeKey(String)} writes the same for a name without characters that a format can escape.
     *
     * @param encoder The encoder
     * @return The keys-aware encoder, or {@code null} for an encoder that is given names
     * @since 3.3
     */
    static @Nullable KeysAwareEncoder whereRequired(Encoder encoder) {
        return encoder instanceof KeysAwareEncoder keysAwareEncoder && keysAwareEncoder.requiresKeys() ? keysAwareEncoder : null;
    }

    /**
     * Whether this encoder has to be given the key set. An encoder that writes the same for the name of a key, and as
     * fast for one that is a constant, returns {@code false}, so that generated code names the key. That is asked only
     * for names of ASCII letters, digits and a few characters that no format escapes. Others come from the key set.
     *
     * @return Whether the key set says more than the name of a key
     * @since 3.3
     */
    default boolean requiresKeys() {
        return true;
    }

    /**
     * Encode a key by index from the supplied key set.
     *
     * @param keys The keys
     * @param index The key index
     * @throws IOException If an unrecoverable error occurs
     */
    void encodeKey(Keys keys, int index) throws IOException;

    /**
     * Encode a string value by index from the supplied set of constant values, such as the
     * serialized names of the constants of an enum. An encoder can write a value it prepared once
     * for the set instead of encoding the string again.
     *
     * @param values The values
     * @param index The value index
     * @throws IOException If an unrecoverable error occurs
     * @since 3.3
     */
    default void encodeStringValue(Keys values, int index) throws IOException {
        encodeString(KeysSupport.keyAt(values, index));
    }

    /**
     * Encode a key by index from the supplied key set with any encoder.
     *
     * @param encoder The encoder
     * @param keys The keys
     * @param index The key index
     * @throws IOException If an unrecoverable error occurs
     * @since 3.3
     */
    static void encodeKey(Encoder encoder, Keys keys, int index) throws IOException {
        if (encoder instanceof KeysAwareEncoder keysAwareEncoder) {
            keysAwareEncoder.encodeKey(keys, index);
        } else {
            encoder.encodeKey(KeysSupport.keyAt(keys, index));
        }
    }

    /**
     * Encode a string value by index from the supplied set of constant values with any encoder.
     *
     * @param encoder The encoder
     * @param values The values
     * @param index The value index
     * @throws IOException If an unrecoverable error occurs
     * @since 3.3
     */
    static void encodeStringValue(Encoder encoder, Keys values, int index) throws IOException {
        if (encoder instanceof KeysAwareEncoder keysAwareEncoder) {
            keysAwareEncoder.encodeStringValue(values, index);
        } else {
            encoder.encodeString(KeysSupport.keyAt(values, index));
        }
    }
}
