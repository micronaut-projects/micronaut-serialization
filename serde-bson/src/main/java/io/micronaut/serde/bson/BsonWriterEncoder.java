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
package io.micronaut.serde.bson;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareEncoder;
import io.micronaut.serde.KeysSupport;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.exceptions.SerdeException;
import org.bson.BsonBinary;
import org.bson.BsonWriter;
import org.bson.types.Decimal128;
import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Bson implementation of {@link Encoder}.
 *
 * @author Denis Stepanov
 */
@Internal
public final class BsonWriterEncoder extends LimitingStream implements KeysAwareEncoder {
    private static final int BSON_KEYS_INDEX = KeysSupport.indexOf(new BsonKeysProvider());

    private final BsonWriter bsonWriter;
    private final boolean isArray;
    @Nullable
    private final BsonWriterEncoder parent;

    @Nullable
    private String currentKey;
    @Nullable
    private Keys currentKeys;
    private String @Nullable [] currentKeyNames;
    private int currentIndex = 0;
    /**
     * The child encoders, reused for the next structure once the previous one is finished.
     */
    @Nullable
    private BsonWriterEncoder objectChild;
    @Nullable
    private BsonWriterEncoder arrayChild;

    public BsonWriterEncoder(BsonWriter bsonWriter, RemainingLimits remainingLimits) {
        super(remainingLimits);
        this.bsonWriter = bsonWriter;
        this.isArray = false;
        this.parent = null;
    }

    private BsonWriterEncoder(BsonWriterEncoder parent, RemainingLimits remainingLimits, boolean isArray) {
        super(remainingLimits);
        this.bsonWriter = parent.bsonWriter;
        this.isArray = isArray;
        this.parent = parent;
    }

    private void reset() {
        currentKey = null;
        currentIndex = 0;
    }

    private void postEncodeValue() {
        currentIndex++;
    }

    @Override
    public Encoder encodeArray(Argument<?> type) throws SerdeException {
        bsonWriter.writeStartArray();
        BsonWriterEncoder child = arrayChild;
        if (child == null) {
            child = new BsonWriterEncoder(this, childLimits(), true);
            arrayChild = child;
        } else {
            child.reset();
        }
        return child;
    }

    @Override
    public Encoder encodeObject(Argument<?> type) throws SerdeException {
        bsonWriter.writeStartDocument();
        BsonWriterEncoder child = objectChild;
        if (child == null) {
            child = new BsonWriterEncoder(this, childLimits(), false);
            objectChild = child;
        } else {
            child.reset();
        }
        return child;
    }

    @Override
    public void finishStructure() {
        if (parent == null) {
            throw new IllegalStateException("Not in a structure");
        }
        if (isArray) {
            bsonWriter.writeEndArray();
        } else {
            bsonWriter.writeEndDocument();
        }
        parent.postEncodeValue();
    }

    @Override
    public void encodeKey(String key) {
        this.currentKey = key;
        bsonWriter.writeName(key);
    }

    @Override
    public void encodeKey(Keys keys, int index) {
        encodeKey(keyName(keys, index));
    }

    private String keyName(Keys keys, int index) {
        String[] keyNames = currentKeyNames;
        if (keys != currentKeys || keyNames == null) {
            keyNames = (String[]) KeysSupport.get(keys, BSON_KEYS_INDEX)[BsonKeysProvider.KEY_NAMES_INDEX];
            currentKeys = keys;
            currentKeyNames = keyNames;
        }
        return keyNames[index];
    }

    @Override
    public void encodeString(String value) {
        bsonWriter.writeString(value);
        postEncodeValue();
    }

    @Override
    public void encodeBoolean(boolean value) {
        bsonWriter.writeBoolean(value);
        postEncodeValue();
    }

    @Override
    public void encodeByte(byte value) {
        bsonWriter.writeInt32(value);
        postEncodeValue();
    }

    @Override
    public void encodeShort(short value) {
        bsonWriter.writeInt32(value);
        postEncodeValue();
    }

    @Override
    public void encodeChar(char value) {
        bsonWriter.writeInt32(value);
        postEncodeValue();
    }

    @Override
    public void encodeInt(int value) {
        bsonWriter.writeInt32(value);
        postEncodeValue();
    }

    @Override
    public void encodeLong(long value) {
        bsonWriter.writeInt64(value);
        postEncodeValue();
    }

    @Override
    public void encodeFloat(float value) {
        bsonWriter.writeDouble(value);
        postEncodeValue();
    }

    @Override
    public boolean allowsWholeFloatsAsIntegers() {
        return true;
    }

    @Override
    public void encodeDouble(double value) {
        bsonWriter.writeDouble(value);
        postEncodeValue();
    }

    @Override
    public void encodeBigInteger(BigInteger value) {
        encodeBigDecimal(new BigDecimal(value));
    }

    @Override
    public void encodeBigDecimal(BigDecimal value) {
        bsonWriter.writeDecimal128(new Decimal128(value));
        postEncodeValue();
    }

    @Override
    public void encodeBinary(byte[] data) throws IOException {
        bsonWriter.writeBinaryData(new BsonBinary(data));
        postEncodeValue();
    }

    @Override
    public void encodeNull() {
        bsonWriter.writeNull();
        postEncodeValue();
    }

    @Override
    public String currentPath() {
        StringBuilder builder = new StringBuilder();
        @Nullable BsonWriterEncoder enc = this;
        while (enc != null) {
            if (enc != this) {
                builder.insert(0, "->");
            }
            if (enc.currentKey == null) {
                if (enc.parent != null) {
                    builder.insert(0, enc.currentIndex);
                }
            } else {
                builder.insert(0, enc.currentKey);
            }
            enc = enc.parent;
        }
        return builder.toString();
    }

    public void encodeDecimal128(Decimal128 value) {
        bsonWriter.writeDecimal128(value);
        postEncodeValue();
    }

    public void encodeObjectId(ObjectId value) {
        bsonWriter.writeObjectId(value);
        postEncodeValue();
    }

    public BsonWriter getBsonWriter() {
        return bsonWriter;
    }
}
