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
package io.micronaut.serde.jackson;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareEncoder;
import io.micronaut.serde.KeysSupport;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.SerializableString;
import tools.jackson.core.TokenStreamContext;
import tools.jackson.core.json.JsonGeneratorBase;
import tools.jackson.core.json.JsonWriteFeature;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Implementation of the {@link io.micronaut.serde.Encoder} interface for Jackson.
 */
public abstract class JacksonEncoder extends LimitingStream implements KeysAwareEncoder {
    private static final int JACKSON_KEYS_INDEX = KeysSupport.indexOf(new JacksonKeysProvider());

    protected final JsonGenerator generator;
    @Nullable
    private final JacksonEncoder parent;

    @Nullable
    private JacksonEncoder child;
    @Nullable
    private Keys currentKeys;
    private SerializableString @Nullable [] currentSerializableKeys;
    @Nullable
    private Keys currentValues;
    private SerializableString @Nullable [] currentSerializableValues;
    // Whether constant values can be written pre-encoded: the pre-encoded form only has the standard JSON escapes
    private final boolean preEncodedValues;
    // Whether the name of a key is known to be written as its pre-encoded form is: that is so for JSON with the default
    // quote character, which a generator does not tell, and the standard escapes
    private final boolean namesAsKeys;

    private JacksonEncoder(JacksonEncoder parent, RemainingLimits remainingLimits) {
        super(remainingLimits);
        this.generator = parent.generator;
        this.parent = parent;
        this.preEncodedValues = parent.preEncodedValues;
        this.namesAsKeys = parent.namesAsKeys;
    }

    private JacksonEncoder(JsonGenerator generator, RemainingLimits remainingLimits, boolean defaultQuote) {
        super(remainingLimits);
        this.generator = generator;
        this.parent = null;
        boolean json = generator instanceof JsonGeneratorBase;
        boolean standardEscaping = generator instanceof JsonGeneratorBase jsonGenerator && hasStandardEscaping(jsonGenerator);
        this.namesAsKeys = defaultQuote && standardEscaping;
        this.preEncodedValues = !json || standardEscaping;
    }

    /**
     * @param generator The generator
     * @return Whether the generator escapes strings as the pre-encoded values are: no custom escapes, no further
     * characters escaped, and the escaping features at their defaults
     */
    private static boolean hasStandardEscaping(JsonGeneratorBase generator) {
        return generator.getHighestNonEscapedChar() == 0
            && generator.getCharacterEscapes() == null
            && isDefault(generator, JsonWriteFeature.ESCAPE_NON_ASCII)
            && isDefault(generator, JsonWriteFeature.ESCAPE_FORWARD_SLASHES)
            && isDefault(generator, JsonWriteFeature.WRITE_HEX_UPPER_CASE)
            && isDefault(generator, JsonWriteFeature.COMBINE_UNICODE_SURROGATES_IN_UTF8);
    }

    private static boolean isDefault(JsonGeneratorBase generator, JsonWriteFeature feature) {
        return generator.isEnabled(feature) == feature.enabledByDefault();
    }

    public static Encoder create(JsonGenerator generator) {
        return create(generator, DEFAULT_LIMITS);
    }

    /**
     * Create a new encoder.
     *
     * @param generator       The jackson-core generator to write to
     * @param remainingLimits The maximum nesting depth
     * @return The encoder
     */
    @Internal
    public static Encoder create(JsonGenerator generator, RemainingLimits remainingLimits) {
        return new ReuseChildEncoder(generator, remainingLimits, false);
    }

    /**
     * Create a new encoder for a generator that is known to have the default quote character, as one of a factory that
     * is built without another. The keys are then written by their names where that gives the same.
     *
     * @param generator       The jackson-core generator to write to
     * @param remainingLimits The maximum nesting depth
     * @return The encoder
     */
    static Encoder createWithDefaultQuote(JsonGenerator generator, RemainingLimits remainingLimits) {
        return new ReuseChildEncoder(generator, remainingLimits, true);
    }

    void checkChild() {
        if (child != null) {
            throw new IllegalStateException("There is still an unfinished child generator");
        }
        if (parent != null && parent.child != this) {
            throw new IllegalStateException("This child generator has already completed");
        }
    }

    JacksonEncoder makeArrayChildEncoder() throws SerdeException {
        return new ArrayEncoder(this, childLimits());
    }

    @Override
    public final Encoder encodeArray(Argument<?> type) throws IOException {
        checkChild();

        generator.writeStartArray();
        JacksonEncoder arrayEncoder = makeArrayChildEncoder();
        child = arrayEncoder;
        return arrayEncoder;
    }

    JacksonEncoder makeObjectChildEncoder() throws SerdeException {
        return new ObjectEncoder(this, childLimits());
    }

    @Override
    public final Encoder encodeObject(Argument<?> type) throws IOException {
        checkChild();

        generator.writeStartObject();
        JacksonEncoder objectEncoder = makeObjectChildEncoder();
        child = objectEncoder;
        return objectEncoder;
    }

    @Override
    public final void finishStructure() throws IOException {
        checkChild();
        finishStructureToken();
        if (parent != null) {
            parent.child = null;
        }
    }

    @Override
    public final void close() throws IOException {
        finishStructure();
    }

    protected abstract void finishStructureToken() throws IOException;

    @Override
    public String currentPath() {
        final TokenStreamContext outputContext = generator.streamWriteContext();
        return outputContext.pathAsPointer().toString();
    }

    @Override
    public final void encodeKey(String key) throws IOException {
        generator.writeName(key);
    }

    @Override
    public final boolean requiresKeys() {
        return !namesAsKeys;
    }

    @Override
    public final void encodeKey(Keys keys, int index) throws IOException {
        generator.writeName(serializableKey(keys, index));
    }

    private SerializableString serializableKey(Keys keys, int index) {
        SerializableString[] serializableKeys = currentSerializableKeys;
        if (keys != currentKeys || serializableKeys == null) {
            serializableKeys = (SerializableString[]) KeysSupport.get(keys, JACKSON_KEYS_INDEX)[JacksonKeysProvider.SERIALIZABLE_KEYS_INDEX];
            currentKeys = keys;
            currentSerializableKeys = serializableKeys;
        }
        return serializableKeys[index];
    }

    @Override
    public final void encodeStringValue(Keys values, int index) throws IOException {
        // The quoted UTF-8 form of a constant value is encoded once and reused
        SerializableString[] serializableValues = currentSerializableValues;
        if (values != currentValues || serializableValues == null) {
            serializableValues = (SerializableString[]) KeysSupport.get(values, JACKSON_KEYS_INDEX)[JacksonKeysProvider.SERIALIZABLE_KEYS_INDEX];
            currentValues = values;
            currentSerializableValues = serializableValues;
        }
        if (preEncodedValues) {
            generator.writeString(serializableValues[index]);
        } else {
            // escaping configured on the generator, such as ESCAPE_NON_ASCII, applies to the value
            generator.writeString(serializableValues[index].getValue());
        }
    }

    @Override
    public final void encodeString(String value) throws IOException {
        generator.writeString(value);
    }

    @Override
    public final void encodeBoolean(boolean value) throws IOException {
        generator.writeBoolean(value);
    }

    @Override
    public final void encodeByte(byte value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public final void encodeShort(short value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public final void encodeChar(char value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public final void encodeInt(int value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public final void encodeLong(long value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public final void encodeFloat(float value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public boolean allowsWholeFloatsAsIntegers() {
        return true;
    }

    @Override
    public final void encodeDouble(double value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public final void encodeBigInteger(BigInteger value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public final void encodeBigDecimal(BigDecimal value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public void encodeBinary(byte[] data) throws IOException {
        generator.writeBinary(data);
    }

    @Override
    public final void encodeNull() throws IOException {
        generator.writeNull();
    }

    private static final class ArrayEncoder extends JacksonEncoder {
        ArrayEncoder(JacksonEncoder parent, RemainingLimits remainingLimits) {
            super(parent, remainingLimits);
        }

        @Override
        protected void finishStructureToken() throws IOException {
            generator.writeEndArray();
        }
    }

    private static final class ObjectEncoder extends JacksonEncoder {
        ObjectEncoder(JacksonEncoder parent, RemainingLimits remainingLimits) {
            super(parent, remainingLimits);
        }

        @Override
        protected void finishStructureToken() throws IOException {
            generator.writeEndObject();
        }
    }

    private static final class OuterEncoder extends JacksonEncoder {
        OuterEncoder(JsonGenerator generator, RemainingLimits remainingLimits) {
            super(generator, remainingLimits, false);
        }

        @Override
        protected void finishStructureToken() {
            throw new IllegalStateException("Not in structure");
        }
    }

    private static final class ReuseChildEncoder extends JacksonEncoder {
        private long type = 0;
        private int depth = 0;

        ReuseChildEncoder(JsonGenerator generator, RemainingLimits remainingLimits, boolean defaultQuote) {
            super(generator, remainingLimits, defaultQuote);
        }

        @Override
        protected void finishStructureToken() throws IOException {
            if (depth == 0) {
                throw new IllegalStateException("Not in structure");
            }
            decreaseDepth();
            depth--;
            if ((type & 1) == 0) {
                generator.writeEndObject();
            } else {
                generator.writeEndArray();
            }
            type >>>= 1;
        }

        @Override
        JacksonEncoder makeArrayChildEncoder() throws SerdeException {
            if (depth == 64) {
                return super.makeArrayChildEncoder();
            } else {
                increaseDepth();
                depth++;
                type = (type << 1) | 1;
                return this;
            }
        }

        @Override
        JacksonEncoder makeObjectChildEncoder() throws SerdeException {
            if (depth == 64) {
                return super.makeObjectChildEncoder();
            } else {
                increaseDepth();
                depth++;
                type = type << 1;
                return this;
            }
        }

        @Override
        void checkChild() {
        }
    }
}
