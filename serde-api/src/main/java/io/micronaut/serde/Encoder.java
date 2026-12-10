/*
 * Copyright 2017-2021 original authors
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

import io.micronaut.core.type.Argument;
import io.micronaut.serde.util.BinaryCodecUtil;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Core interface for encoding a serialization format such as JSON.
 *
 * @since 1.0.0
 */
public interface Encoder extends AutoCloseable {
    /**
     * Encodes an array.
     * @param type The array type, never {@code null}
     * @return The encoder, never {@code null}
     * @throws IOException if an error occurs
     */
    Encoder encodeArray(Argument<?> type) throws IOException;

    /**
     * Encodes an object.
     * @param type The object type, never {@code null}
     * @return The encoder, never {@code null}
     * @throws IOException if an error occurs
     */
    Encoder encodeObject(Argument<?> type) throws IOException;

    /**
     * Finalize a previously created structure, like an array or object.
     * @throws IOException If an error occurs
     */
    void finishStructure() throws IOException;

    /**
     * Finalize the current structure. Equivalent to calling {@link #finishStructure()}.
     * @throws IOException If an unrecoverable error occurs
     */
    @Override
    default void close() throws IOException {
        finishStructure();
    }

    /**
     * Encode a key.
     * @param key The key, never {@code null}
     * @throws IOException If an error occurs
     */
    void encodeKey(String key) throws IOException;

    /**
     * Encode a string.
     * @param value The string, never {@code null}
     * @throws IOException If an error occurs
     */
    void encodeString(String value) throws IOException;

    /**
     * Encode a boolean.
     * @param value The boolean
     * @throws IOException If an error occurs
     */
    void encodeBoolean(boolean value) throws IOException;

    /**
     * Encode a byte.
     * @param value The byte
     * @throws IOException If an error occurs
     */
    void encodeByte(byte value) throws IOException;

    /**
     * Encode a short.
     * @param value The short
     * @throws IOException If an error occurs
     */
    void encodeShort(short value) throws IOException;

    /**
     * Encode a char.
     * @param value The char
     * @throws IOException If an error occurs
     */
    void encodeChar(char value) throws IOException;

    /**
     * Encode an int.
     * @param value The int
     * @throws IOException If an error occurs
     */
    void encodeInt(int value) throws IOException;

    /**
     * Encode a long.
     * @param value The long
     * @throws IOException If an error occurs
     */
    void encodeLong(long value) throws IOException;

    /**
     * Encode a float.
     * @param value The float
     * @throws IOException If an error occurs
     */
    void encodeFloat(float value) throws IOException;

    /**
     * Encode a double.
     * @param value The double
     * @throws IOException If an error occurs
     */
    void encodeDouble(double value) throws IOException;

    /**
     * Whether a {@code double} or a {@code float} that holds a whole number can be written with
     * {@link #encodeLong(long)} and still be read as the same value, which
     * {@link io.micronaut.serde.config.SerializationConfiguration.Feature#WRITE_WHOLE_FLOATS_AS_INTEGERS} relies
     * on. It is so for a format that writes a number as text or with its own type, and the encoder of such a
     * format answers {@code true}. The default is {@code false}, and the feature then does not apply: an encoder
     * says nothing about its format otherwise, and in a format whose encoding of a value follows the declared
     * type of its field, such as Protocol Buffers, an integer written for a {@code double} field is lost to a
     * reader. An encoder that forwards to another encoder answers what that encoder answers.
     *
     * @return Whether a whole floating-point value can be written as an integer
     * @since 3.3.0
     */
    default boolean allowsWholeFloatsAsIntegers() {
        return false;
    }

    /**
     * Encode a BigInteger.
     * @param value The BigInteger, never {@code null}
     * @throws IOException If an error occurs
     */
    void encodeBigInteger(BigInteger value) throws IOException;

    /**
     * Encode a BigDecimal.
     * @param value The BigDecimal, never {@code null}
     * @throws IOException If an error occurs
     */
    void encodeBigDecimal(BigDecimal value) throws IOException;

    /**
     * Encode the given binary data. The shape of the data in the output is unspecified, the only
     * requirement is that the equivalent {@link Decoder#decodeBinary()} must be able to parse to
     * the same data.
     *
     * @param data The input data
     * @since 2.1
     * @implNote For symmetry with {@link Decoder#decodeBinary()}, the default implementation
     * writes to an array, but most implementations should write base64 instead.
     */
    default void encodeBinary(byte[] data) throws IOException {
        BinaryCodecUtil.encodeToArray(this, data);
    }

    /**
     * Encode {@code null}.
     * @throws IOException If an error occurs
     */
    void encodeNull() throws IOException;

    /**
     * Return an analysis of the current path.
     *
     * @return The current path if known
     */
    default String currentPath() {
        return "";
    }
}
