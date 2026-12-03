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
package io.micronaut.serde.support.serializers;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.UnsafeBeanReadProperty;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareEncoder;
import io.micronaut.serde.ObjectSerializer;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.exceptions.path.ReferencePath;
import io.micronaut.serde.support.util.DecoderValueKind;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.Objects;

/**
 * Runtime object serializer optimized for repeatedly writing the same bean shape.
 * It snapshots the bean properties into a flat descriptor array so the hot path can
 * index directly into properties, arguments, reference paths, serializers, scalar
 * value kinds, and precomputed {@link Keys}. Property names are written through
 * {@link KeysAwareEncoder} so encoders that support indexed keys can avoid
 * repeated string lookup or allocation.
 * <p>
 * If every property serializer is available when this serializer is constructed,
 * serialization uses a resolved path that skips per-property serializer lookup.
 * Scalar serializers that expose a {@link DecoderValueKind.Provider} are also
 * written directly with the corresponding encoder primitive method when no
 * property-level formatting or feature override is active.
 * <p>
 * The retained unrolling strategy is a smaller variant of the Jackson-style
 * {@code UnrolledBeanSerializer} experiment. Instead of storing a separate
 * field for each property and dispatching small beans through a size-specific
 * fall-through switch, this serializer keeps the shared array-based machinery
 * and emits four consecutive property writes in each counted-loop iteration.
 * A fall-through tail switch then writes the remaining zero to three
 * properties. That keeps the hot path free of iterator allocation and reduces
 * loop branches without duplicating serializer state or error-path handling.
 *
 * @param <T> The bean type
 * @author Denis Stepanov
 * @since 1.0
 */
@Internal
final class SimpleObjectSerializer<T> implements ObjectSerializer<T> {

    private static final byte KIND_SERIALIZER = 0;
    private static final byte KIND_STRING = 1;
    private static final byte KIND_PRIMITIVE_BOOLEAN = 2;
    private static final byte KIND_PRIMITIVE_BYTE = 3;
    private static final byte KIND_PRIMITIVE_SHORT = 4;
    private static final byte KIND_PRIMITIVE_CHAR = 5;
    private static final byte KIND_PRIMITIVE_INT = 6;
    private static final byte KIND_PRIMITIVE_LONG = 7;
    private static final byte KIND_PRIMITIVE_FLOAT = 8;
    private static final byte KIND_PRIMITIVE_DOUBLE = 9;
    private static final byte KIND_BOXED_BOOLEAN = 10;
    private static final byte KIND_BOXED_BYTE = 11;
    private static final byte KIND_BOXED_SHORT = 12;
    private static final byte KIND_BOXED_CHAR = 13;
    private static final byte KIND_BOXED_INT = 14;
    private static final byte KIND_BOXED_LONG = 15;
    private static final byte KIND_BOXED_FLOAT = 16;
    private static final byte KIND_BOXED_DOUBLE = 17;

    private final ResolvedProperty<T>[] properties;
    private final Keys keys;
    private final boolean serializersResolved;

    @SuppressWarnings({"unchecked"})
    SimpleObjectSerializer(SerBean<T> serBean) {
        int size = serBean.writeProperties.size();
        this.properties = new ResolvedProperty[size];
        boolean resolved = true;
        for (int i = 0; i < size; i++) {
            SerBean.SerProperty<T, Object> property = serBean.writeProperties.get(i);
            Serializer<Object> serializer = property.serializer;
            byte valueKind = serializer == null ? DecoderValueKind.NONE_CODE : directValueKind(property, serializer);
            UnsafeBeanReadProperty<T, Object> beanProperty = property instanceof SerBean.PropSerProperty<T, Object> prop
                ? prop.beanProperty
                : null;
            byte dispatchKind = dispatchKind(valueKind, property.primitive && beanProperty != null);
            this.properties[i] = new ResolvedProperty<>(
                property,
                beanProperty,
                serializer,
                property.argument,
                property.getReferencePath(),
                dispatchKind
            );
            resolved &= serializer != null;
        }
        this.keys = serBean.propertyKeys;
        this.serializersResolved = resolved;
    }

    @Override
    public void serialize(Encoder encoder, EncoderContext context, Argument<? extends T> type, T value) throws IOException {
        KeysAwareEncoder childEncoder = KeysAwareEncoder.of(encoder.encodeObject(type));
        if (serializersResolved) {
            serializeResolvedProperties(childEncoder, context, value);
            childEncoder.finishStructure();
            return;
        }
        serializeProperties(childEncoder, context, value);
        childEncoder.finishStructure();
    }

    private void serializeProperties(KeysAwareEncoder childEncoder, EncoderContext context, T value) throws IOException {
        int i = 0;
        int left = properties.length;
        if (left > 3) {
            do {
                serializeProperty(childEncoder, context, value, i);
                serializeProperty(childEncoder, context, value, i + 1);
                serializeProperty(childEncoder, context, value, i + 2);
                serializeProperty(childEncoder, context, value, i + 3);
                i += 4;
                left -= 4;
            } while (left > 3);
        }
        switch (left) {
            case 3:
                serializeProperty(childEncoder, context, value, i++);
                // fall through
            case 2:
                serializeProperty(childEncoder, context, value, i++);
                // fall through
            case 1:
                serializeProperty(childEncoder, context, value, i);
                // fall through
            default:
        }
    }

    private void serializeResolvedProperties(KeysAwareEncoder childEncoder, EncoderContext context, T value) throws IOException {
        int i = 0;
        int left = properties.length;
        if (left > 3) {
            do {
                serializeResolvedProperty(childEncoder, context, value, i);
                serializeResolvedProperty(childEncoder, context, value, i + 1);
                serializeResolvedProperty(childEncoder, context, value, i + 2);
                serializeResolvedProperty(childEncoder, context, value, i + 3);
                i += 4;
                left -= 4;
            } while (left > 3);
        }
        switch (left) {
            case 3:
                serializeResolvedProperty(childEncoder, context, value, i++);
                // fall through
            case 2:
                serializeResolvedProperty(childEncoder, context, value, i++);
                // fall through
            case 1:
                serializeResolvedProperty(childEncoder, context, value, i);
                // fall through
            default:
        }
    }

    @Override
    public void serializeInto(Encoder encoder, EncoderContext context, Argument<? extends T> type, T value) throws IOException {
        KeysAwareEncoder keysAwareEncoder = KeysAwareEncoder.of(encoder);
        if (serializersResolved) {
            serializeResolvedPropertiesInto(keysAwareEncoder, context, value);
            return;
        }
        serializePropertiesInto(keysAwareEncoder, context, value);
    }

    private void serializePropertiesInto(KeysAwareEncoder keysAwareEncoder, EncoderContext context, T value) throws IOException {
        int i = 0;
        int left = properties.length;
        if (left > 3) {
            do {
                serializePropertyInto(keysAwareEncoder, context, value, i);
                serializePropertyInto(keysAwareEncoder, context, value, i + 1);
                serializePropertyInto(keysAwareEncoder, context, value, i + 2);
                serializePropertyInto(keysAwareEncoder, context, value, i + 3);
                i += 4;
                left -= 4;
            } while (left > 3);
        }
        switch (left) {
            case 3:
                serializePropertyInto(keysAwareEncoder, context, value, i++);
                // fall through
            case 2:
                serializePropertyInto(keysAwareEncoder, context, value, i++);
                // fall through
            case 1:
                serializePropertyInto(keysAwareEncoder, context, value, i);
                // fall through
            default:
        }
    }

    private void serializeResolvedPropertiesInto(KeysAwareEncoder keysAwareEncoder, EncoderContext context, T value) throws IOException {
        int i = 0;
        int left = properties.length;
        if (left > 3) {
            do {
                serializeResolvedPropertyInto(keysAwareEncoder, context, value, i);
                serializeResolvedPropertyInto(keysAwareEncoder, context, value, i + 1);
                serializeResolvedPropertyInto(keysAwareEncoder, context, value, i + 2);
                serializeResolvedPropertyInto(keysAwareEncoder, context, value, i + 3);
                i += 4;
                left -= 4;
            } while (left > 3);
        }
        switch (left) {
            case 3:
                serializeResolvedPropertyInto(keysAwareEncoder, context, value, i++);
                // fall through
            case 2:
                serializeResolvedPropertyInto(keysAwareEncoder, context, value, i++);
                // fall through
            case 1:
                serializeResolvedPropertyInto(keysAwareEncoder, context, value, i);
                // fall through
            default:
        }
    }

    private void serializeProperty(KeysAwareEncoder encoder, EncoderContext context, T value, int index) throws IOException {
        try {
            serializePropertyInto(encoder, context, value, index);
        } catch (SerdeException e) {
            e.getPath().add(properties[index].referencePath);
            throw e;
        }
    }

    private void serializeResolvedProperty(KeysAwareEncoder encoder, EncoderContext context, T value, int index) throws IOException {
        try {
            serializeResolvedPropertyInto(encoder, context, value, index);
        } catch (SerdeException e) {
            e.getPath().add(properties[index].referencePath);
            throw e;
        }
    }

    private void serializePropertyInto(KeysAwareEncoder encoder, EncoderContext context, T value, int index) throws IOException {
        ResolvedProperty<T> entry = properties[index];
        Serializer<Object> serializer = entry.serializer;
        if (serializer != null) {
            serializeResolvedPropertyInto(encoder, context, value, index);
            return;
        }
        encoder.encodeKey(keys, index);
        SerBean.SerProperty<T, Object> property = entry.property;
        serializer = Objects.requireNonNull(property.serializer);
        byte valueKind = directValueKind(property, serializer);
        if (property.primitive && valueKind != DecoderValueKind.NONE_CODE && property.serializeDirectPrimitive(encoder, value, valueKind)) {
            return;
        }
        Object v = entry.get(value);
        if (v == null) {
            encoder.encodeNull();
            return;
        }
        if (valueKind != DecoderValueKind.NONE_CODE) {
            serializeDirectValue(encoder, v, valueKind);
            return;
        }
        serializer.serialize(encoder, context, entry.argument, v);
    }

    @SuppressWarnings("NullAway")
    private void serializeResolvedPropertyInto(KeysAwareEncoder encoder, EncoderContext context, T value, int index) throws IOException {
        encoder.encodeKey(keys, index);
        ResolvedProperty<T> entry = properties[index];
        switch (entry.dispatchKind) {
            case KIND_STRING -> {
                String s = (String) entry.get(value);
                if (s == null) {
                    encoder.encodeNull();
                } else {
                    encoder.encodeString(s);
                }
            }
            case KIND_PRIMITIVE_INT -> encoder.encodeInt(entry.beanProperty.getIntUnsafe(value));
            case KIND_PRIMITIVE_LONG -> encoder.encodeLong(entry.beanProperty.getLongUnsafe(value));
            case KIND_PRIMITIVE_BOOLEAN -> encoder.encodeBoolean(entry.beanProperty.getBooleanUnsafe(value));
            case KIND_PRIMITIVE_DOUBLE -> encoder.encodeDouble(entry.beanProperty.getDoubleUnsafe(value));
            case KIND_PRIMITIVE_FLOAT -> encoder.encodeFloat(entry.beanProperty.getFloatUnsafe(value));
            case KIND_PRIMITIVE_BYTE -> encoder.encodeByte(entry.beanProperty.getByteUnsafe(value));
            case KIND_PRIMITIVE_SHORT -> encoder.encodeShort(entry.beanProperty.getShortUnsafe(value));
            case KIND_PRIMITIVE_CHAR -> encoder.encodeChar(entry.beanProperty.getCharUnsafe(value));
            case KIND_SERIALIZER -> {
                Object v = entry.get(value);
                if (v == null) {
                    encoder.encodeNull();
                } else {
                    entry.serializer.serialize(encoder, context, entry.argument, v);
                }
            }
            case KIND_BOXED_BOOLEAN -> {
                Object v = entry.get(value);
                if (v == null) {
                    encoder.encodeNull();
                } else {
                    encoder.encodeBoolean((Boolean) v);
                }
            }
            case KIND_BOXED_INT -> {
                Object v = entry.get(value);
                if (v == null) {
                    encoder.encodeNull();
                } else {
                    encoder.encodeInt((Integer) v);
                }
            }
            case KIND_BOXED_LONG -> {
                Object v = entry.get(value);
                if (v == null) {
                    encoder.encodeNull();
                } else {
                    encoder.encodeLong((Long) v);
                }
            }
            case KIND_BOXED_DOUBLE -> {
                Object v = entry.get(value);
                if (v == null) {
                    encoder.encodeNull();
                } else {
                    encoder.encodeDouble((Double) v);
                }
            }
            case KIND_BOXED_FLOAT -> {
                Object v = entry.get(value);
                if (v == null) {
                    encoder.encodeNull();
                } else {
                    encoder.encodeFloat((Float) v);
                }
            }
            case KIND_BOXED_BYTE -> {
                Object v = entry.get(value);
                if (v == null) {
                    encoder.encodeNull();
                } else {
                    encoder.encodeByte((Byte) v);
                }
            }
            case KIND_BOXED_SHORT -> {
                Object v = entry.get(value);
                if (v == null) {
                    encoder.encodeNull();
                } else {
                    encoder.encodeShort((Short) v);
                }
            }
            case KIND_BOXED_CHAR -> {
                Object v = entry.get(value);
                if (v == null) {
                    encoder.encodeNull();
                } else {
                    encoder.encodeChar((Character) v);
                }
            }
            default -> throw new IllegalStateException("Unsupported dispatch kind: " + entry.dispatchKind);
        }
    }

    private static byte dispatchKind(byte valueKind, boolean directPrimitive) {
        return switch (valueKind) {
            case DecoderValueKind.NONE_CODE -> KIND_SERIALIZER;
            case DecoderValueKind.STRING_CODE -> KIND_STRING;
            case DecoderValueKind.BOOLEAN_CODE -> directPrimitive ? KIND_PRIMITIVE_BOOLEAN : KIND_BOXED_BOOLEAN;
            case DecoderValueKind.BYTE_CODE -> directPrimitive ? KIND_PRIMITIVE_BYTE : KIND_BOXED_BYTE;
            case DecoderValueKind.SHORT_CODE -> directPrimitive ? KIND_PRIMITIVE_SHORT : KIND_BOXED_SHORT;
            case DecoderValueKind.CHAR_CODE -> directPrimitive ? KIND_PRIMITIVE_CHAR : KIND_BOXED_CHAR;
            case DecoderValueKind.INT_CODE -> directPrimitive ? KIND_PRIMITIVE_INT : KIND_BOXED_INT;
            case DecoderValueKind.LONG_CODE -> directPrimitive ? KIND_PRIMITIVE_LONG : KIND_BOXED_LONG;
            case DecoderValueKind.FLOAT_CODE -> directPrimitive ? KIND_PRIMITIVE_FLOAT : KIND_BOXED_FLOAT;
            case DecoderValueKind.DOUBLE_CODE -> directPrimitive ? KIND_PRIMITIVE_DOUBLE : KIND_BOXED_DOUBLE;
            default -> KIND_SERIALIZER;
        };
    }

    private static byte directValueKind(SerBean.SerProperty<?, Object> property, Serializer<Object> serializer) {
        if (property.format == null
            && property.featuresWith.isEmpty()
            && property.featuresWithout.isEmpty()
            && serializer instanceof DecoderValueKind.Provider decoderValueKind) {
            return decoderValueKind.decoderValueKind().code();
        }
        return DecoderValueKind.NONE_CODE;
    }

    private static void serializeDirectValue(Encoder encoder, Object value, byte valueKind) throws IOException {
        switch (valueKind) {
            case DecoderValueKind.STRING_CODE -> encoder.encodeString((String) value);
            case DecoderValueKind.BOOLEAN_CODE -> encoder.encodeBoolean((Boolean) value);
            case DecoderValueKind.BYTE_CODE -> encoder.encodeByte((Byte) value);
            case DecoderValueKind.SHORT_CODE -> encoder.encodeShort((Short) value);
            case DecoderValueKind.CHAR_CODE -> encoder.encodeChar((Character) value);
            case DecoderValueKind.INT_CODE -> encoder.encodeInt((Integer) value);
            case DecoderValueKind.LONG_CODE -> encoder.encodeLong((Long) value);
            case DecoderValueKind.FLOAT_CODE -> encoder.encodeFloat((Float) value);
            case DecoderValueKind.DOUBLE_CODE -> encoder.encodeDouble((Double) value);
            default -> throw new IllegalStateException("Unsupported encoder value kind: " + valueKind);
        }
    }

    private static final class ResolvedProperty<T> {
        final SerBean.SerProperty<T, Object> property;
        @Nullable
        final UnsafeBeanReadProperty<T, Object> beanProperty;
        @Nullable
        final Serializer<Object> serializer;
        final Argument<Object> argument;
        final ReferencePath referencePath;
        final byte dispatchKind;

        ResolvedProperty(SerBean.SerProperty<T, Object> property,
                         @Nullable UnsafeBeanReadProperty<T, Object> beanProperty,
                         @Nullable Serializer<Object> serializer,
                         Argument<Object> argument,
                         ReferencePath referencePath,
                         byte dispatchKind) {
            this.property = property;
            this.beanProperty = beanProperty;
            this.serializer = serializer;
            this.argument = argument;
            this.referencePath = referencePath;
            this.dispatchKind = dispatchKind;
        }

        @Nullable
        Object get(T value) {
            return beanProperty != null ? beanProperty.getUnsafe(value) : property.get(value);
        }
    }

}
