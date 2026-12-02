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
package io.micronaut.serde.jackson;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.json.JsonSyntaxException;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareDecoder;
import io.micronaut.serde.KeysSupport;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.config.CoercionPolicy;
import io.micronaut.serde.config.CoercionPolicy.Coercion;
import io.micronaut.serde.config.CoercionPolicy.Shape;
import io.micronaut.serde.config.CoercionPolicy.Target;
import io.micronaut.serde.exceptions.InvalidFormatException;
import io.micronaut.serde.exceptions.NullValueSerdeException;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.util.BinaryCodecUtil;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.Base64Variants;
import tools.jackson.core.JsonToken;

import java.io.EOFException;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * Direct UTF-8 JSON {@link KeysAwareDecoder} operating straight over a {@code byte[]} for
 * standard Jackson JSON read configuration.
 *
 * <p>Decodes unescaped ASCII strings directly via {@link StandardCharsets#ISO_8859_1} without an
 * intermediate {@code char[]} or {@code StringUTF16.compress}, matches object keys directly on raw
 * UTF-8 byte slices with per-depth sequential prediction, and slices {@link #decodeBuffer()}
 * subtrees in O(1) without materializing {@link JsonNode} trees.</p>
 */
@Internal
final class Utf8JsonByteDecoder extends LimitingStream implements KeysAwareDecoder {

    private static final int JACKSON_KEYS_INDEX = KeysSupport.indexOf(new JacksonKeysProvider());

    private static final int STATE_ROOT = 0;
    private static final int STATE_OBJECT_FIRST = 1;
    private static final int STATE_OBJECT_AFTER_VALUE = 2;
    private static final int STATE_ARRAY_FIRST = 3;
    private static final int STATE_ARRAY_AFTER_VALUE = 4;
    private static final int STATE_OBJECT_VALUE = 5;
    private static final int STATE_ARRAY_VALUE = 6;

    private static final int MIN_BYTE_I = -128;
    private static final int MAX_BYTE_I = 255;

    final byte[] buf;
    final int end;
    final int integerShapes;
    final int decimalShapes;
    int pos;
    char @Nullable [] scratchChars;

    private final CoercionPolicy coercionPolicy;
    private final int booleanShapes;
    private final int stringShapes;
    private final int charShapes;

    private int state;
    private int depth;
    private boolean currentIsArray;
    private long containerArrayMask;
    private byte @Nullable [] deepContainerStack;

    @Nullable
    private Keys currentKeys;
    private Utf8JsonKeyMatcher currentMatcher = Utf8JsonKeyMatcher.EMPTY;
    private boolean sequentialKeyMatching;
    private int sequentialKeyIndex;
    private int objectDepth;
    @Nullable
    private Keys pendingRestoredKeys;
    private @Nullable Keys @Nullable [] savedObjectKeys;
    private int @Nullable [] savedObjectKeyStates;

    @Nullable
    private String pendingUnknownKey;
    private int pendingKeyStart = -1;
    private int pendingKeyEnd;
    private boolean pendingKeyAscii;

    private boolean currentlyUnwrappingArray;

    private Utf8JsonByteDecoder(byte[] buf,
                                int start,
                                int end,
                                RemainingLimits remainingLimits,
                                CoercionPolicy coercionPolicy) throws IOException {
        super(remainingLimits);
        this.buf = buf;
        this.pos = start;
        this.end = end;
        this.coercionPolicy = coercionPolicy;
        this.integerShapes = coercionPolicy.allowedShapes(Target.INTEGER);
        this.decimalShapes = coercionPolicy.allowedShapes(Target.DECIMAL);
        this.booleanShapes = coercionPolicy.allowedShapes(Target.BOOLEAN);
        this.stringShapes = coercionPolicy.allowedShapes(Target.STRING);
        this.charShapes = coercionPolicy.allowedShapes(Target.CHAR);
        // Skip optional UTF-8 BOM
        if (this.pos + 2 < this.end
            && (buf[this.pos] & 0xFF) == 0xEF
            && (buf[this.pos + 1] & 0xFF) == 0xBB
            && (buf[this.pos + 2] & 0xFF) == 0xBF) {
            this.pos += 3;
        }
        skipWs();
        if (this.pos >= this.end) {
            throw new EOFException("No JSON input to parse");
        }
    }

    static Utf8JsonByteDecoder create(byte[] data,
                                      RemainingLimits remainingLimits,
                                      CoercionPolicy coercionPolicy) throws IOException {
        return new Utf8JsonByteDecoder(data, 0, data.length, remainingLimits, coercionPolicy);
    }

    static boolean isUtf8Compatible(byte[] data) {
        if (data.length < 2) {
            return true;
        }
        int b0 = data[0] & 0xFF;
        int b1 = data[1] & 0xFF;
        // Reject UTF-16/UTF-32 BOMs or NUL bytes in leading bytes so Jackson's bootstrapper handles them.
        if (b0 == 0 || b1 == 0) {
            return false;
        }
        return !((b0 == 0xFE && b1 == 0xFF) || (b0 == 0xFF && b1 == 0xFE));
    }

    @Override
    public CoercionPolicy getCoercionPolicy() {
        return coercionPolicy;
    }

    @Override
    public IOException createDeserializationException(String message, @Nullable Object invalidValue) {
        if (invalidValue != null) {
            return new InvalidFormatException(message + " at byte offset " + pos, null, invalidValue);
        }
        return new SerdeException(message + " at byte offset " + pos);
    }

    @Override
    public Decoder decodeArray(Argument<?> type) throws IOException {
        return decodeArray();
    }

    @Override
    public Decoder decodeArray() throws IOException {
        int p = pos;
        if (state < STATE_OBJECT_VALUE || p >= end || buf[p] != '[') {
            prepareValue();
            p = pos;
            if (p >= end || buf[p] != '[') {
                throw unexpectedToken(JsonToken.START_ARRAY, p < end ? buf[p] : 0);
            }
        }
        pos = p + 1;
        increaseDepth();
        pushContainer(true);
        state = STATE_ARRAY_FIRST;
        return this;
    }

    @Override
    public boolean hasNextArrayValue() throws IOException {
        int s = state;
        if (s == STATE_ARRAY_VALUE) {
            return true;
        }
        int p = pos;
        byte[] b = buf;
        int e = end;
        if (p < e && b[p] <= ' ') {
            p = skipWsFrom(p);
            pos = p;
        }
        if (p >= e) {
            throw syntaxError("Unexpected end-of-input in array");
        }
        byte c = b[p];
        if (c == ']') {
            return false;
        }
        if (s == STATE_ARRAY_AFTER_VALUE) {
            if (c != ',') {
                throw syntaxError("Expected ',' or ']' in array");
            }
            p++;
            if (p < e && b[p] <= ' ') {
                p = skipWsFrom(p);
            }
            if (p >= e || b[p] == ']') {
                throw syntaxError("Unexpected ']' after ',' in array");
            }
            pos = p;
        }
        state = STATE_ARRAY_VALUE;
        return true;
    }

    @Override
    public Decoder decodeObject(Argument<?> type) throws IOException {
        return decodeObject();
    }

    @Override
    public Decoder decodeObject() throws IOException {
        int p = pos;
        if (state < STATE_OBJECT_VALUE || p >= end || buf[p] != '{') {
            prepareValue();
            p = pos;
            if (p >= end || buf[p] != '{') {
                throw unexpectedToken(JsonToken.START_OBJECT, p < end ? buf[p] : 0);
            }
        }
        pos = p + 1;
        increaseDepth();
        pushContainer(false);
        state = STATE_OBJECT_FIRST;
        enterObject();
        return this;
    }

    @Override
    public int decodeKey(Keys keys) throws IOException {
        if (pendingUnknownKey != null || pendingKeyStart >= 0) {
            return MATCH_UNKNOWN_NAME;
        }
        int p = pos;
        byte[] b = buf;
        int e = end;
        if (p < e && b[p] <= ' ') {
            p = skipWsFrom(p);
        }
        if (p >= e) {
            pos = p;
            throw syntaxError("Unexpected end-of-input in object");
        }
        byte c = b[p];
        if (c == '}') {
            pos = p;
            return MATCH_END_OBJECT;
        }
        if (state == STATE_OBJECT_AFTER_VALUE) {
            if (c != ',') {
                pos = p;
                throw syntaxError("Expected ',' or '}' in object");
            }
            p++;
            if (p < e && b[p] <= ' ') {
                p = skipWsFrom(p);
            }
            if (p >= e) {
                pos = p;
                throw syntaxError("Unexpected end-of-input after ',' in object");
            }
            c = b[p];
        }
        if (c != '"') {
            pos = p;
            throw syntaxError("Expected property name string");
        }
        p++; // past opening '"'
        Utf8JsonKeyMatcher matcher = loadKeys(keys);
        if (sequentialKeyMatching) {
            int seqIdx = sequentialKeyIndex;
            int[] totalLens = matcher.seqTotalLen;
            if (seqIdx < totalLens.length) {
                int totalLen = totalLens[seqIdx];
                if (totalLen > 0) {
                    if (totalLen <= 8) {
                        if (p + 8 <= e
                            && (((long) Utf8JsonKeyMatcher.LONG_LE.get(b, p)) & matcher.seqMask0[seqIdx]) == matcher.seqWord0[seqIdx]) {
                            pos = p + totalLen;
                            sequentialKeyIndex = seqIdx + 1;
                            state = STATE_OBJECT_VALUE;
                            return seqIdx;
                        }
                    } else if (p + 16 <= e
                        && ((long) Utf8JsonKeyMatcher.LONG_LE.get(b, p)) == matcher.seqWord0[seqIdx]
                        && (((long) Utf8JsonKeyMatcher.LONG_LE.get(b, p + 8)) & matcher.seqMask1[seqIdx]) == matcher.seqWord1[seqIdx]) {
                        pos = p + totalLen;
                        sequentialKeyIndex = seqIdx + 1;
                        state = STATE_OBJECT_VALUE;
                        return seqIdx;
                    }
                }
                int matchedLen = matcher.matchSequential(b, p, e, seqIdx);
                if (matchedLen >= 0) {
                    p += matchedLen + 1; // past closing '"'
                    if (p < e && b[p] == ':') {
                        pos = p + 1;
                    } else {
                        pos = p;
                        consumeColonSlow();
                    }
                    sequentialKeyIndex = seqIdx + 1;
                    state = STATE_OBJECT_VALUE;
                    return seqIdx;
                }
            }
            sequentialKeyMatching = false;
        }
        return decodeKeyNonSequential(keys, matcher, p);
    }

    private int decodeKeyNonSequential(Keys keys, Utf8JsonKeyMatcher matcher, int keyStart) throws IOException {
        byte[] b = buf;
        int e = end;
        int p = keyStart;
        boolean ascii = true;
        while (p < e) {
            byte c = b[p];
            if (c == '"') {
                int len = p - keyStart;
                int afterQuote = p + 1;
                if (afterQuote < e && b[afterQuote] == ':') {
                    pos = afterQuote + 1;
                } else {
                    pos = afterQuote;
                    consumeColonSlow();
                }
                state = STATE_OBJECT_VALUE;
                int matched = matcher.matchRaw(b, keyStart, len, ascii);
                if (matched >= 0) {
                    return matched;
                }
                if (matched == Utf8JsonKeyMatcher.FALLBACK_STRING_MATCH) {
                    String key = new String(b, keyStart, len, StandardCharsets.UTF_8);
                    int idx = keys.indexOf(key);
                    if (idx >= 0) {
                        return idx;
                    }
                    pendingUnknownKey = key;
                    return MATCH_UNKNOWN_NAME;
                }
                pendingKeyStart = keyStart;
                pendingKeyEnd = p;
                pendingKeyAscii = ascii;
                return MATCH_UNKNOWN_NAME;
            }
            if (c == '\\') {
                String key = decodeStringSlow(keyStart, p, false);
                consumeColonSlow();
                state = STATE_OBJECT_VALUE;
                int idx = keys.indexOf(key);
                if (idx >= 0) {
                    return idx;
                }
                pendingUnknownKey = key;
                return MATCH_UNKNOWN_NAME;
            }
            if (c < 0) {
                ascii = false;
            } else if (c < 0x20) {
                throw syntaxError("Unescaped control character in property name");
            }
            p++;
        }
        throw syntaxError("Unexpected end-of-input in property name");
    }

    @Override
    public @Nullable String decodeKey() throws IOException {
        String pending = pendingUnknownKey;
        if (pending != null) {
            pendingUnknownKey = null;
            return pending;
        }
        if (pendingKeyStart >= 0) {
            String key = new String(
                buf,
                pendingKeyStart,
                pendingKeyEnd - pendingKeyStart,
                pendingKeyAscii ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8
            );
            pendingKeyStart = -1;
            return key;
        }
        int p = pos;
        byte[] b = buf;
        int e = end;
        if (p < e && b[p] <= ' ') {
            p = skipWsFrom(p);
        }
        if (p >= e) {
            pos = p;
            throw syntaxError("Unexpected end-of-input in object");
        }
        byte c = b[p];
        if (c == '}') {
            pos = p;
            return null;
        }
        if (state == STATE_OBJECT_AFTER_VALUE) {
            if (c != ',') {
                pos = p;
                throw syntaxError("Expected ',' or '}' in object");
            }
            p++;
            if (p < e && b[p] <= ' ') {
                p = skipWsFrom(p);
            }
            if (p >= e) {
                pos = p;
                throw syntaxError("Unexpected end-of-input after ',' in object");
            }
            c = b[p];
        }
        if (c != '"') {
            pos = p;
            throw syntaxError("Expected property name string");
        }
        String key = readStringAfterOpenQuote(p + 1, false);
        consumeColonSlow();
        state = STATE_OBJECT_VALUE;
        return key;
    }

    @Override
    public String decodeString() throws IOException {
        String value = decodeStringNullable();
        if (value == null) {
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_STRING, JsonToken.VALUE_NULL);
        }
        return value;
    }

    @Override
    public @Nullable String decodeStringNullable() throws IOException {
        int s = state;
        int p = pos;
        byte[] b = buf;
        int e = end;
        if (s < STATE_OBJECT_VALUE || p >= e || b[p] != '"') {
            prepareValue();
            s = state;
            p = pos;
            if (p >= e || b[p] != '"') {
                return decodeStringNullableSlow();
            }
        }
        int start = p + 1;
        p = start;
        int swarEnd = e - 8;
        while (p <= swarEnd) {
            long w = (long) Utf8JsonKeyMatcher.LONG_LE.get(b, p);
            long lowOrNonAscii = ((w - 0x2020202020202020L) | w) & 0x8080808080808080L;
            long q = w ^ 0x2222222222222222L;
            long hasQuote = (q - 0x0101010101010101L) & ~q & 0x8080808080808080L;
            long sl = w ^ 0x5C5C5C5C5C5C5C5CL;
            long hasSlash = (sl - 0x0101010101010101L) & ~sl & 0x8080808080808080L;
            long mask = lowOrNonAscii | hasQuote | hasSlash;
            if (mask != 0L) {
                p += Long.numberOfTrailingZeros(mask) >>> 3;
                break;
            }
            p += 8;
        }
        while (p < e) {
            byte c = b[p];
            if (c == '"') {
                pos = p + 1;
                if (s != STATE_ROOT) {
                    state = s == STATE_OBJECT_VALUE ? STATE_OBJECT_AFTER_VALUE : STATE_ARRAY_AFTER_VALUE;
                }
                return new String(b, start, p - start, StandardCharsets.ISO_8859_1);
            }
            if (c < 0x20 || c == '\\') {
                return decodeStringSlow(start, p, true);
            }
            p++;
        }
        throw syntaxError("Unexpected end-of-input in String value");
    }

    private @Nullable String decodeStringNullableSlow() throws IOException {
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == 'n') {
            consumeNullLiteral();
            return null;
        }
        if (c == '[') {
            checkCoercion(stringShapes, Target.STRING, Shape.ARRAY, null);
            if (beginUnwrapArray()) {
                String unwrapped = decodeString();
                if (endUnwrapArray()) {
                    return unwrapped;
                }
                throw createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw unexpectedToken(JsonToken.VALUE_STRING, c);
        }
        if (c == 't' || c == 'f') {
            boolean boolVal = consumeBooleanLiteral();
            if ((stringShapes & Shape.BOOLEAN.bit()) == 0) {
                throw coercionFailure(Target.STRING, Shape.BOOLEAN, boolVal ? "true" : "false");
            }
            return boolVal ? "true" : "false";
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            int start = p;
            boolean isFloat = scanNumberEnd();
            String raw = new String(buf, start, pos - start, StandardCharsets.ISO_8859_1);
            Shape shape = isFloat ? Shape.FLOAT_NUMBER : Shape.INTEGER_NUMBER;
            if ((stringShapes & shape.bit()) == 0) {
                throw coercionFailure(Target.STRING, shape, raw);
            }
            finishValue();
            return raw;
        }
        throw unexpectedToken(JsonToken.VALUE_STRING, c);
    }

    @Override
    public boolean decodeBoolean() throws IOException {
        prepareValue();
        int p = pos;
        byte[] b = buf;
        if (p < end) {
            byte c = b[p];
            if (c == 't' && p + 4 <= end
                && b[p + 1] == 'r' && b[p + 2] == 'u' && b[p + 3] == 'e'
                && isDelimiter(p + 4)) {
                pos = p + 4;
                finishValue();
                return true;
            }
            if (c == 'f' && p + 5 <= end
                && b[p + 1] == 'a' && b[p + 2] == 'l' && b[p + 3] == 's' && b[p + 4] == 'e'
                && isDelimiter(p + 5)) {
                pos = p + 5;
                finishValue();
                return false;
            }
        }
        Boolean value = decodeBooleanSlow(false);
        return Boolean.TRUE.equals(value);
    }

    @Override
    public @Nullable Boolean decodeBooleanNullable() throws IOException {
        prepareValue();
        int p = pos;
        byte[] b = buf;
        if (p < end) {
            byte c = b[p];
            if (c == 't' && p + 4 <= end
                && b[p + 1] == 'r' && b[p + 2] == 'u' && b[p + 3] == 'e'
                && isDelimiter(p + 4)) {
                pos = p + 4;
                finishValue();
                return Boolean.TRUE;
            }
            if (c == 'f' && p + 5 <= end
                && b[p + 1] == 'a' && b[p + 2] == 'l' && b[p + 3] == 's' && b[p + 4] == 'e'
                && isDelimiter(p + 5)) {
                pos = p + 5;
                finishValue();
                return Boolean.FALSE;
            }
            if (c == 'n' && p + 4 <= end
                && b[p + 1] == 'u' && b[p + 2] == 'l' && b[p + 3] == 'l'
                && isDelimiter(p + 4)) {
                pos = p + 4;
                finishValue();
                return null;
            }
        }
        return decodeBooleanSlow(true);
    }

    private @Nullable Boolean decodeBooleanSlow(boolean nullable) throws IOException {
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == 'n') {
            consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_TRUE, JsonToken.VALUE_NULL);
        }
        if (c == 't' || c == 'f') {
            return consumeBooleanLiteral();
        }
        if (c == '"') {
            String str = readStringAfterOpenQuote(p + 1, true);
            if ((booleanShapes & Shape.STRING.bit()) == 0) {
                throw coercionFailure(Target.BOOLEAN, Shape.STRING, str);
            }
            return "true".equals(str.trim());
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            int start = p;
            boolean isFloat = scanNumberEnd();
            String raw = new String(buf, start, pos - start, StandardCharsets.ISO_8859_1);
            Shape shape = isFloat ? Shape.FLOAT_NUMBER : Shape.INTEGER_NUMBER;
            if ((booleanShapes & shape.bit()) == 0) {
                throw coercionFailure(Target.BOOLEAN, shape, raw);
            }
            finishValue();
            if (isFloat) {
                return Float.parseFloat(raw) != 0.0f;
            }
            return Double.parseDouble(raw) != 0.0d;
        }
        if (c == '[') {
            checkCoercion(booleanShapes, Target.BOOLEAN, Shape.ARRAY, null);
            if (beginUnwrapArray()) {
                boolean unwrapped = decodeBoolean();
                if (endUnwrapArray()) {
                    return unwrapped;
                }
                throw createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw unexpectedToken(JsonToken.VALUE_TRUE, c);
        }
        throw unexpectedToken(JsonToken.VALUE_TRUE, c);
    }

    @Override
    public int decodeInt() throws IOException {
        prepareValue();
        int p = pos;
        byte[] b = buf;
        int e = end;
        if (p < e) {
            byte c = b[p];
            if (c >= '1' && c <= '9') {
                int val = c - '0';
                p++;
                while (p < e) {
                    byte d = b[p];
                    if (d >= '0' && d <= '9') {
                        int digit = d - '0';
                        if (val > 214748364 || (val == 214748364 && digit > 7)) {
                            return decodeIntSlowNonNull();
                        }
                        val = val * 10 + digit;
                        p++;
                    } else if (d == '.' || d == 'e' || d == 'E') {
                        return decodeIntSlowNonNull();
                    } else if (isDelimiterByte(d)) {
                        pos = p;
                        finishValue();
                        return val;
                    } else {
                        throw syntaxError("Unexpected character in number");
                    }
                }
                pos = p;
                finishValue();
                return val;
            }
            if (c == '0') {
                if (p + 1 >= e || isDelimiterByte(b[p + 1])) {
                    pos = p + 1;
                    finishValue();
                    return 0;
                }
            } else if (c == '-' && p + 1 < e) {
                byte d0 = b[p + 1];
                if (d0 >= '1' && d0 <= '9') {
                    int val = -(d0 - '0');
                    p += 2;
                    while (p < e) {
                        byte d = b[p];
                        if (d >= '0' && d <= '9') {
                            int digit = d - '0';
                            if (val < -214748364 || (val == -214748364 && digit > 8)) {
                                return decodeIntSlowNonNull();
                            }
                            val = val * 10 - digit;
                            p++;
                        } else if (d == '.' || d == 'e' || d == 'E') {
                            return decodeIntSlowNonNull();
                        } else if (isDelimiterByte(d)) {
                            pos = p;
                            finishValue();
                            return val;
                        } else {
                            throw syntaxError("Unexpected character in number");
                        }
                    }
                    pos = p;
                    finishValue();
                    return val;
                }
            }
        }
        return decodeIntSlowNonNull();
    }

    @Override
    public @Nullable Integer decodeIntNullable() throws IOException {
        prepareValue();
        int p = pos;
        if (p + 4 <= end && buf[p] == 'n'
            && buf[p + 1] == 'u' && buf[p + 2] == 'l' && buf[p + 3] == 'l'
            && isDelimiter(p + 4)) {
            pos = p + 4;
            finishValue();
            return null;
        }
        return decodeInt();
    }

    private int decodeIntSlowNonNull() throws IOException {
        return Objects.requireNonNull(decodeIntSlow(false));
    }

    private @Nullable Integer decodeIntSlow(boolean nullable) throws IOException {
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == 'n') {
            consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NULL);
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            int start = p;
            boolean isFloat = scanNumberEnd();
            String raw = new String(buf, start, pos - start, StandardCharsets.ISO_8859_1);
            if (isFloat) {
                if ((integerShapes & Shape.FLOAT_NUMBER.bit()) == 0) {
                    throw coercionFailure(Target.INTEGER, Shape.FLOAT_NUMBER, raw);
                }
                finishValue();
                double d = Double.parseDouble(raw);
                if (d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
                    throw createDeserializationException("Numeric value (" + raw + ") out of range of int", raw);
                }
                return (int) d;
            }
            finishValue();
            try {
                return Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                throw createDeserializationException("Numeric value (" + raw + ") out of range of int", raw);
            }
        }
        if (c == '"') {
            String str = readStringAfterOpenQuote(p + 1, true);
            if ((integerShapes & Shape.STRING.bit()) == 0) {
                throw coercionFailure(Target.INTEGER, Shape.STRING, str);
            }
            try {
                return Integer.parseInt(str);
            } catch (NumberFormatException e) {
                throw createDeserializationException("Unable to coerce string to integer", str);
            }
        }
        if (c == 't' || c == 'f') {
            boolean bVal = consumeBooleanLiteral();
            if ((integerShapes & Shape.BOOLEAN.bit()) == 0) {
                throw coercionFailure(Target.INTEGER, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return bVal ? 1 : 0;
        }
        if (c == '[') {
            checkCoercion(integerShapes, Target.INTEGER, Shape.ARRAY, null);
            if (beginUnwrapArray()) {
                int unwrapped = decodeInt();
                if (endUnwrapArray()) {
                    return unwrapped;
                }
                throw createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
        }
        throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
    }

    @Override
    public long decodeLong() throws IOException {
        prepareValue();
        int p = pos;
        byte[] b = buf;
        int e = end;
        if (p < e) {
            byte c = b[p];
            if (c >= '1' && c <= '9') {
                long val = (long) c - '0';
                p++;
                while (p < e) {
                    byte d = b[p];
                    if (d >= '0' && d <= '9') {
                        int digit = d - '0';
                        if (val > 922337203685477580L || (val == 922337203685477580L && digit > 7)) {
                            return decodeLongSlowNonNull();
                        }
                        val = val * 10L + digit;
                        p++;
                    } else if (d == '.' || d == 'e' || d == 'E') {
                        return decodeLongSlowNonNull();
                    } else if (isDelimiterByte(d)) {
                        pos = p;
                        finishValue();
                        return val;
                    } else {
                        throw syntaxError("Unexpected character in number");
                    }
                }
                pos = p;
                finishValue();
                return val;
            }
            if (c == '0') {
                if (p + 1 >= e || isDelimiterByte(b[p + 1])) {
                    pos = p + 1;
                    finishValue();
                    return 0L;
                }
            } else if (c == '-' && p + 1 < e) {
                byte d0 = b[p + 1];
                if (d0 >= '1' && d0 <= '9') {
                    long val = -(d0 - '0');
                    p += 2;
                    while (p < e) {
                        byte d = b[p];
                        if (d >= '0' && d <= '9') {
                            int digit = d - '0';
                            if (val < -922337203685477580L || (val == -922337203685477580L && digit > 8)) {
                                return decodeLongSlowNonNull();
                            }
                            val = val * 10L - digit;
                            p++;
                        } else if (d == '.' || d == 'e' || d == 'E') {
                            return decodeLongSlowNonNull();
                        } else if (isDelimiterByte(d)) {
                            pos = p;
                            finishValue();
                            return val;
                        } else {
                            throw syntaxError("Unexpected character in number");
                        }
                    }
                    pos = p;
                    finishValue();
                    return val;
                }
            }
        }
        return decodeLongSlowNonNull();
    }

    @Override
    public @Nullable Long decodeLongNullable() throws IOException {
        prepareValue();
        int p = pos;
        if (p + 4 <= end && buf[p] == 'n'
            && buf[p + 1] == 'u' && buf[p + 2] == 'l' && buf[p + 3] == 'l'
            && isDelimiter(p + 4)) {
            pos = p + 4;
            finishValue();
            return null;
        }
        return decodeLong();
    }

    private long decodeLongSlowNonNull() throws IOException {
        return Objects.requireNonNull(decodeLongSlow(false));
    }

    private @Nullable Long decodeLongSlow(boolean nullable) throws IOException {
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == 'n') {
            consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NULL);
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            int start = p;
            boolean isFloat = scanNumberEnd();
            String raw = new String(buf, start, pos - start, StandardCharsets.ISO_8859_1);
            if (isFloat) {
                if ((integerShapes & Shape.FLOAT_NUMBER.bit()) == 0) {
                    throw coercionFailure(Target.INTEGER, Shape.FLOAT_NUMBER, raw);
                }
                finishValue();
                BigDecimal bd = new BigDecimal(raw);
                BigInteger bi = bd.toBigInteger();
                if (bi.bitLength() > 63) {
                    throw createDeserializationException("Numeric value (" + raw + ") out of range of long", raw);
                }
                return bi.longValue();
            }
            finishValue();
            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException e) {
                throw createDeserializationException("Numeric value (" + raw + ") out of range of long", raw);
            }
        }
        if (c == '"') {
            String str = readStringAfterOpenQuote(p + 1, true);
            if ((integerShapes & Shape.STRING.bit()) == 0) {
                throw coercionFailure(Target.INTEGER, Shape.STRING, str);
            }
            try {
                return Long.parseLong(str);
            } catch (NumberFormatException e) {
                throw createDeserializationException("Unable to coerce string to integer", str);
            }
        }
        if (c == 't' || c == 'f') {
            boolean bVal = consumeBooleanLiteral();
            if ((integerShapes & Shape.BOOLEAN.bit()) == 0) {
                throw coercionFailure(Target.INTEGER, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return bVal ? 1L : 0L;
        }
        if (c == '[') {
            checkCoercion(integerShapes, Target.INTEGER, Shape.ARRAY, null);
            if (beginUnwrapArray()) {
                long unwrapped = decodeLong();
                if (endUnwrapArray()) {
                    return unwrapped;
                }
                throw createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
        }
        throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
    }

    @Override
    public byte decodeByte() throws IOException {
        return Objects.requireNonNull(decodeByteInternal(false));
    }

    @Override
    public @Nullable Byte decodeByteNullable() throws IOException {
        return decodeByteInternal(true);
    }

    private @Nullable Byte decodeByteInternal(boolean nullable) throws IOException {
        prepareValue();
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == 'n') {
            consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NULL);
        }
        if (c == 't' || c == 'f') {
            boolean bVal = consumeBooleanLiteral();
            if ((integerShapes & Shape.BOOLEAN.bit()) == 0) {
                throw coercionFailure(Target.INTEGER, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return (byte) (bVal ? 1 : 0);
        }
        if (c == '[') {
            checkCoercion(integerShapes, Target.INTEGER, Shape.ARRAY, null);
            if (beginUnwrapArray()) {
                byte unwrapped = decodeByte();
                if (endUnwrapArray()) {
                    return unwrapped;
                }
                throw createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            int val = decodeInt();
            if (val < MIN_BYTE_I || val > MAX_BYTE_I) {
                throw createDeserializationException("Numeric value (" + val + ") out of range of Java byte", val);
            }
            return (byte) val;
        }
        if (c == '"') {
            String str = readStringAfterOpenQuote(p + 1, true);
            if ((integerShapes & Shape.STRING.bit()) == 0) {
                throw coercionFailure(Target.INTEGER, Shape.STRING, str);
            }
            throw createDeserializationException("Current token (VALUE_STRING) not numeric, can not use numeric value accessors", str);
        }
        throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
    }

    @Override
    public short decodeShort() throws IOException {
        return Objects.requireNonNull(decodeShortInternal(false));
    }

    @Override
    public @Nullable Short decodeShortNullable() throws IOException {
        return decodeShortInternal(true);
    }

    private @Nullable Short decodeShortInternal(boolean nullable) throws IOException {
        prepareValue();
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == 'n') {
            consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NULL);
        }
        if (c == 't' || c == 'f') {
            boolean bVal = consumeBooleanLiteral();
            if ((integerShapes & Shape.BOOLEAN.bit()) == 0) {
                throw coercionFailure(Target.INTEGER, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return (short) (bVal ? 1 : 0);
        }
        if (c == '[') {
            checkCoercion(integerShapes, Target.INTEGER, Shape.ARRAY, null);
            if (beginUnwrapArray()) {
                short unwrapped = decodeShort();
                if (endUnwrapArray()) {
                    return unwrapped;
                }
                throw createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            int val = decodeInt();
            if (val < Short.MIN_VALUE || val > Short.MAX_VALUE) {
                throw createDeserializationException("Numeric value (" + val + ") out of range of Java short", val);
            }
            return (short) val;
        }
        if (c == '"') {
            String str = readStringAfterOpenQuote(p + 1, true);
            if ((integerShapes & Shape.STRING.bit()) == 0) {
                throw coercionFailure(Target.INTEGER, Shape.STRING, str);
            }
            throw createDeserializationException("Current token (VALUE_STRING) not numeric, can not use numeric value accessors", str);
        }
        throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
    }

    @Override
    public char decodeChar() throws IOException {
        return Objects.requireNonNull(decodeCharInternal(false));
    }

    @Override
    public @Nullable Character decodeCharNullable() throws IOException {
        return decodeCharInternal(true);
    }

    private @Nullable Character decodeCharInternal(boolean nullable) throws IOException {
        prepareValue();
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == '"') {
            String str = readStringAfterOpenQuote(p + 1, true);
            if (str.length() != 1) {
                throw createDeserializationException("When decoding char value, must give a single character", str);
            }
            return str.charAt(0);
        }
        if (c == 'n') {
            consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NULL);
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            int start = p;
            boolean isFloat = scanNumberEnd();
            String raw = new String(buf, start, pos - start, StandardCharsets.ISO_8859_1);
            if (isFloat) {
                if ((charShapes & Shape.FLOAT_NUMBER.bit()) == 0) {
                    throw coercionFailure(Target.CHAR, Shape.FLOAT_NUMBER, raw);
                }
                finishValue();
                return (char) (int) Double.parseDouble(raw);
            }
            finishValue();
            return (char) Integer.parseInt(raw);
        }
        if (c == 't' || c == 'f') {
            boolean bVal = consumeBooleanLiteral();
            if ((charShapes & Shape.BOOLEAN.bit()) == 0) {
                throw coercionFailure(Target.CHAR, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return (char) (bVal ? 1 : 0);
        }
        if (c == '[') {
            checkCoercion(charShapes, Target.CHAR, Shape.ARRAY, null);
            if (beginUnwrapArray()) {
                char unwrapped = decodeChar();
                if (endUnwrapArray()) {
                    return unwrapped;
                }
                throw createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
        }
        throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
    }

    @Override
    public double decodeDouble() throws IOException {
        prepareValue();
        int p = pos;
        if (p < end) {
            byte c = buf[p];
            if (c == '-' || (c >= '0' && c <= '9')) {
                return parseDoubleFast();
            }
        }
        return Objects.requireNonNull(decodeDoubleSlow(false));
    }

    @Override
    public @Nullable Double decodeDoubleNullable() throws IOException {
        prepareValue();
        int p = pos;
        if (p < end) {
            byte c = buf[p];
            if (c == '-' || (c >= '0' && c <= '9')) {
                return parseDoubleFast();
            }
            if (c == 'n' && p + 4 <= end
                && buf[p + 1] == 'u' && buf[p + 2] == 'l' && buf[p + 3] == 'l'
                && isDelimiter(p + 4)) {
                pos = p + 4;
                finishValue();
                return null;
            }
        }
        return decodeDoubleSlow(true);
    }

    /**
     * Parses a JSON number as {@code double} directly from {@link #buf}. Uses an exact IEEE-754
     * fast path for short decimals and an Eisel-Lemire 128-bit fast path for up to 19 significant
     * digits with decimal exponent in {@code [-30, 30]}, falling back to
     * {@link Double#parseDouble(String)} only for longer, extreme-exponent, or exact-halfway cases.
     */
    private double parseDoubleFast() throws IOException {
        byte[] b = buf;
        int e = end;
        int start = pos;
        int p = start;
        boolean negative = false;
        if (b[p] == '-') {
            negative = true;
            p++;
            if (p >= e) {
                throw syntaxError("Unexpected end-of-input after '-'");
            }
        }
        byte first = b[p];
        if (first < '0' || first > '9') {
            throw syntaxError("Expected digit in number");
        }
        long mantissa = 0L;
        int sigDigits = 0;
        if (first == '0') {
            p++;
            if (p < e && b[p] >= '0' && b[p] <= '9') {
                throw syntaxError("Invalid numeric value: Leading zeroes not allowed");
            }
        } else {
            while (p < e) {
                byte d = b[p];
                if (d < '0' || d > '9') {
                    break;
                }
                if (sigDigits < 19) {
                    mantissa = mantissa * 10L + (d - '0');
                }
                sigDigits++;
                p++;
            }
        }
        int fracDigits = 0;
        if (p < e && b[p] == '.') {
            p++;
            int fracStart = p;
            while (p < e) {
                byte d = b[p];
                if (d < '0' || d > '9') {
                    break;
                }
                if (sigDigits > 0 || d != '0') {
                    if (sigDigits < 19) {
                        mantissa = mantissa * 10L + (d - '0');
                    }
                    sigDigits++;
                }
                fracDigits++;
                p++;
            }
            if (p == fracStart) {
                throw syntaxError("Decimal point not followed by a digit");
            }
        }
        int exp = 0;
        boolean hasExp = false;
        if (p < e && (b[p] == 'e' || b[p] == 'E')) {
            hasExp = true;
            p++;
            boolean expNeg = false;
            if (p < e && (b[p] == '+' || b[p] == '-')) {
                expNeg = b[p] == '-';
                p++;
            }
            int expStart = p;
            while (p < e && b[p] >= '0' && b[p] <= '9') {
                if (exp < 10000) {
                    exp = exp * 10 + (b[p] - '0');
                }
                p++;
            }
            if (p == expStart) {
                throw syntaxError("Exponent indicator not followed by a digit");
            }
            if (expNeg) {
                exp = -exp;
            }
        }
        if (p < e && !isDelimiterByte(b[p])) {
            throw syntaxError("Unexpected character in number");
        }
        pos = p;
        finishValue();
        if (!hasExp && sigDigits <= 15 && fracDigits <= 22) {
            double result = fracDigits == 0 ? (double) mantissa : (double) mantissa / Utf8JsonDoubleParser.EXACT_POW10[fracDigits];
            return negative ? -result : result;
        }
        int exp10 = exp - fracDigits;
        if (sigDigits <= 19 && exp10 >= Utf8JsonDoubleParser.MIN_POW5_EXP && exp10 <= Utf8JsonDoubleParser.MAX_POW5_EXP) {
            double fast = Utf8JsonDoubleParser.tryEiselLemire(mantissa, exp10, negative);
            if (!Double.isNaN(fast)) {
                return fast;
            }
        }
        return Double.parseDouble(new String(b, start, p - start, StandardCharsets.ISO_8859_1));
    }

    private @Nullable Double decodeDoubleSlow(boolean nullable) throws IOException {
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == 'n') {
            consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_FLOAT, JsonToken.VALUE_NULL);
        }
        if (c == '"') {
            String str = readStringAfterOpenQuote(p + 1, true);
            if ((decimalShapes & Shape.STRING.bit()) == 0) {
                throw coercionFailure(Target.DECIMAL, Shape.STRING, str);
            }
            try {
                return Double.parseDouble(str);
            } catch (NumberFormatException e) {
                throw createDeserializationException("Unable to coerce string to double", str);
            }
        }
        if (c == 't' || c == 'f') {
            boolean bVal = consumeBooleanLiteral();
            if ((decimalShapes & Shape.BOOLEAN.bit()) == 0) {
                throw coercionFailure(Target.DECIMAL, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return bVal ? 1.0d : 0.0d;
        }
        if (c == '[') {
            checkCoercion(decimalShapes, Target.DECIMAL, Shape.ARRAY, null);
            if (beginUnwrapArray()) {
                double unwrapped = decodeDouble();
                if (endUnwrapArray()) {
                    return unwrapped;
                }
                throw createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
        }
        throw unexpectedToken(JsonToken.VALUE_NUMBER_FLOAT, c);
    }

    @Override
    public float decodeFloat() throws IOException {
        return Objects.requireNonNull(decodeFloatInternal(false));
    }

    @Override
    public @Nullable Float decodeFloatNullable() throws IOException {
        return decodeFloatInternal(true);
    }

    private @Nullable Float decodeFloatInternal(boolean nullable) throws IOException {
        prepareValue();
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == '-' || (c >= '0' && c <= '9')) {
            int start = p;
            scanNumberEnd();
            String raw = new String(buf, start, pos - start, StandardCharsets.ISO_8859_1);
            finishValue();
            return Float.parseFloat(raw);
        }
        if (c == 'n') {
            consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_FLOAT, JsonToken.VALUE_NULL);
        }
        if (c == '"') {
            String str = readStringAfterOpenQuote(p + 1, true);
            if ((decimalShapes & Shape.STRING.bit()) == 0) {
                throw coercionFailure(Target.DECIMAL, Shape.STRING, str);
            }
            try {
                return Float.parseFloat(str);
            } catch (NumberFormatException e) {
                throw createDeserializationException("Unable to coerce string to float", str);
            }
        }
        if (c == 't' || c == 'f') {
            boolean bVal = consumeBooleanLiteral();
            if ((decimalShapes & Shape.BOOLEAN.bit()) == 0) {
                throw coercionFailure(Target.DECIMAL, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return bVal ? 1.0f : 0.0f;
        }
        if (c == '[') {
            checkCoercion(decimalShapes, Target.DECIMAL, Shape.ARRAY, null);
            if (beginUnwrapArray()) {
                float unwrapped = decodeFloat();
                if (endUnwrapArray()) {
                    return unwrapped;
                }
                throw createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw unexpectedToken(JsonToken.VALUE_NUMBER_FLOAT, c);
        }
        throw unexpectedToken(JsonToken.VALUE_NUMBER_FLOAT, c);
    }

    @Override
    public BigInteger decodeBigInteger() throws IOException {
        BigInteger v = decodeBigIntegerNullable();
        if (v == null) {
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NULL);
        }
        return v;
    }

    @Override
    public @Nullable BigInteger decodeBigIntegerNullable() throws IOException {
        return Utf8JsonExtendedDecoder.decodeBigIntegerNullable(this);
    }

    @Override
    public BigDecimal decodeBigDecimal() throws IOException {
        BigDecimal v = decodeBigDecimalNullable();
        if (v == null) {
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_FLOAT, JsonToken.VALUE_NULL);
        }
        return v;
    }

    @Override
    public @Nullable BigDecimal decodeBigDecimalNullable() throws IOException {
        return Utf8JsonExtendedDecoder.decodeBigDecimalNullable(this);
    }

    @Override
    public Number decodeNumber() throws IOException {
        return Utf8JsonExtendedDecoder.decodeNumber(this);
    }

    @Override
    public byte[] decodeBinary() throws IOException {
        prepareValue();
        int p = pos;
        if (p >= end) {
            throw syntaxError("Unexpected end-of-input");
        }
        byte c = buf[p];
        if (c == '"') {
            String str = readStringAfterOpenQuote(p + 1, true);
            try {
                return Base64Variants.getDefaultVariant().decode(str);
            } catch (IllegalArgumentException e) {
                throw createDeserializationException("Failed to decode base64 binary: " + e.getMessage(), str);
            }
        }
        if (c == '[') {
            return BinaryCodecUtil.decodeFromArray(this);
        }
        throw unexpectedToken(JsonToken.START_ARRAY, c);
    }

    @Override
    public boolean decodeNull() throws IOException {
        int p = pos;
        byte[] b = buf;
        if (state >= STATE_OBJECT_VALUE && p < end) {
            byte c = b[p];
            if (c > ' ' && c != 'n') {
                return false;
            }
        }
        prepareValue();
        p = pos;
        if (p + 4 <= end
            && b[p] == 'n' && b[p + 1] == 'u' && b[p + 2] == 'l' && b[p + 3] == 'l'
            && isDelimiter(p + 4)) {
            pos = p + 4;
            finishValue();
            return true;
        }
        if (p < end && b[p] == 'n') {
            throw syntaxError("Invalid literal starting with 'n'");
        }
        return false;
    }

    @Override
    public @Nullable Object decodeArbitrary() throws IOException {
        return Utf8JsonExtendedDecoder.decodeArbitrary(this);
    }

    @Override
    public JsonNode decodeNode() throws IOException {
        return Utf8JsonExtendedDecoder.decodeNode(this);
    }

    @Override
    public Decoder decodeBuffer() throws IOException {
        prepareValue();
        int valueStart = pos;
        skipValueRaw();
        int valueEnd = pos;
        finishValue();
        return new Utf8JsonByteDecoder(buf, valueStart, valueEnd, ourLimits(), coercionPolicy);
    }

    @Override
    public void skipValue() throws IOException {
        prepareValue();
        skipValueRaw();
        finishValue();
    }

    @Override
    public void finishStructure() throws IOException {
        finishStructure(false);
    }

    @Override
    public void finishStructure(boolean consumeLeftElements) throws IOException {
        if (depth == 0) {
            throw new IllegalStateException("Not in structure");
        }
        if (state == STATE_OBJECT_VALUE) {
            if (!consumeLeftElements) {
                throw new IllegalStateException("Not all elements have been consumed yet");
            }
            pendingUnknownKey = null;
            pendingKeyStart = -1;
            skipValue();
        }
        skipWs();
        byte expectedClose = (byte) (currentIsArray ? ']' : '}');
        if (pos < end && buf[pos] == expectedClose) {
            pos++;
        } else {
            if (!consumeLeftElements) {
                throw new IllegalStateException("Not all elements have been consumed yet");
            }
            if (currentIsArray) {
                while (hasNextArrayValue()) {
                    skipValue();
                }
                skipWs();
                if (pos >= end || buf[pos] != ']') {
                    throw syntaxError("Expected ']' to close array");
                }
                pos++;
            } else {
                while (decodeKey() != null) {
                    skipValue();
                }
                skipWs();
                if (pos >= end || buf[pos] != '}') {
                    throw syntaxError("Expected '}' to close object");
                }
                pos++;
            }
        }
        pendingUnknownKey = null;
        pendingKeyStart = -1;
        if (!currentIsArray) {
            exitObject();
        }
        decreaseDepth();
        popContainer();
    }

    private void skipValueRaw() throws IOException {
        Utf8JsonExtendedDecoder.skipValueRaw(this);
    }

    void stepIn() throws SerdeException {
        increaseDepth();
    }

    void stepOut() {
        decreaseDepth();
    }

    String readStringAfterOpenQuote(int start, boolean finishVal) throws IOException {
        byte[] b = buf;
        int e = end;
        int p = start;
        int swarEnd = e - 8;
        while (p <= swarEnd) {
            long w = (long) Utf8JsonKeyMatcher.LONG_LE.get(b, p);
            long lowOrNonAscii = ((w - 0x2020202020202020L) | w) & 0x8080808080808080L;
            long q = w ^ 0x2222222222222222L;
            long hasQuote = (q - 0x0101010101010101L) & ~q & 0x8080808080808080L;
            long sl = w ^ 0x5C5C5C5C5C5C5C5CL;
            long hasSlash = (sl - 0x0101010101010101L) & ~sl & 0x8080808080808080L;
            long mask = lowOrNonAscii | hasQuote | hasSlash;
            if (mask != 0L) {
                p += Long.numberOfTrailingZeros(mask) >>> 3;
                break;
            }
            p += 8;
        }
        while (p < e) {
            byte c = b[p];
            if (c == '"') {
                pos = p + 1;
                if (finishVal) {
                    finishValue();
                }
                return new String(b, start, p - start, StandardCharsets.ISO_8859_1);
            }
            if (c < 0x20 || c == '\\') {
                return decodeStringSlow(start, p, finishVal);
            }
            p++;
        }
        throw syntaxError("Unexpected end-of-input in String value");
    }

    private String decodeStringSlow(int start, int firstSpecial, boolean finishVal) throws IOException {
        return Utf8JsonStringEscapes.decodeStringSlow(this, start, firstSpecial, finishVal);
    }

    /**
     * Scans a valid JSON number starting at {@link #pos} and advances {@link #pos} past its end.
     *
     * @return {@code true} if the number has a fractional part or exponent
     */
    boolean scanNumberEnd() throws IOException {
        byte[] b = buf;
        int e = end;
        int p = pos;
        if (p < e && b[p] == '-') {
            p++;
        }
        if (p >= e) {
            throw syntaxError("Unexpected end-of-input in number");
        }
        byte first = b[p];
        if (first == '0') {
            p++;
            if (p < e && b[p] >= '0' && b[p] <= '9') {
                throw syntaxError("Invalid numeric value: Leading zeroes not allowed");
            }
        } else if (first >= '1' && first <= '9') {
            p++;
            while (p < e && b[p] >= '0' && b[p] <= '9') {
                p++;
            }
        } else {
            throw syntaxError("Expected digit in number");
        }
        boolean isFloat = false;
        if (p < e && b[p] == '.') {
            isFloat = true;
            p++;
            int fracStart = p;
            while (p < e && b[p] >= '0' && b[p] <= '9') {
                p++;
            }
            if (p == fracStart) {
                throw syntaxError("Decimal point not followed by a digit");
            }
        }
        if (p < e && (b[p] == 'e' || b[p] == 'E')) {
            isFloat = true;
            p++;
            if (p < e && (b[p] == '+' || b[p] == '-')) {
                p++;
            }
            int expStart = p;
            while (p < e && b[p] >= '0' && b[p] <= '9') {
                p++;
            }
            if (p == expStart) {
                throw syntaxError("Exponent indicator not followed by a digit");
            }
        }
        if (p < e && !isDelimiterByte(b[p])) {
            throw syntaxError("Unexpected character in number");
        }
        pos = p;
        return isFloat;
    }

    boolean consumeBooleanLiteral() throws IOException {
        boolean result;
        if (buf[pos] == 't') {
            consumeTrueLiteralRaw();
            result = true;
        } else {
            consumeFalseLiteralRaw();
            result = false;
        }
        finishValue();
        return result;
    }

    void consumeTrueLiteralRaw() throws IOException {
        int p = pos;
        byte[] b = buf;
        if (p + 4 <= end
            && b[p] == 't' && b[p + 1] == 'r' && b[p + 2] == 'u' && b[p + 3] == 'e'
            && isDelimiter(p + 4)) {
            pos = p + 4;
            return;
        }
        throw syntaxError("Invalid literal, expected 'true'");
    }

    void consumeFalseLiteralRaw() throws IOException {
        int p = pos;
        byte[] b = buf;
        if (p + 5 <= end
            && b[p] == 'f' && b[p + 1] == 'a' && b[p + 2] == 'l' && b[p + 3] == 's' && b[p + 4] == 'e'
            && isDelimiter(p + 5)) {
            pos = p + 5;
            return;
        }
        throw syntaxError("Invalid literal, expected 'false'");
    }

    void consumeNullLiteral() throws IOException {
        consumeNullLiteralRaw();
        finishValue();
    }

    void consumeNullLiteralRaw() throws IOException {
        int p = pos;
        byte[] b = buf;
        if (p + 4 <= end
            && b[p] == 'n' && b[p + 1] == 'u' && b[p + 2] == 'l' && b[p + 3] == 'l'
            && isDelimiter(p + 4)) {
            pos = p + 4;
            return;
        }
        throw syntaxError("Invalid literal, expected 'null'");
    }

    boolean beginUnwrapArray() throws IOException {
        if (currentlyUnwrappingArray) {
            return false;
        }
        if (pos >= end || buf[pos] != '[') {
            throw new IllegalStateException("Not an array");
        }
        currentlyUnwrappingArray = true;
        pos++; // consume '['
        pushContainer(true);
        state = STATE_ARRAY_FIRST;
        return true;
    }

    boolean endUnwrapArray() throws IOException {
        currentlyUnwrappingArray = false;
        skipWs();
        if (pos < end && buf[pos] == ']') {
            pos++;
            popContainer();
            return true;
        }
        return false;
    }

    void prepareValue() throws IOException {
        int s = state;
        int p = pos;
        byte[] b = buf;
        int e = end;
        if (s == STATE_OBJECT_VALUE || s == STATE_ARRAY_VALUE || s == STATE_ARRAY_FIRST || s == STATE_ROOT) {
            if (p < e && b[p] <= ' ') {
                pos = skipWsFrom(p);
            }
            return;
        }
        if (s == STATE_ARRAY_AFTER_VALUE) {
            if (p < e && b[p] <= ' ') {
                p = skipWsFrom(p);
            }
            if (p >= e || b[p] != ',') {
                throw syntaxError("Expected ',' in array");
            }
            p++;
            if (p < e && b[p] <= ' ') {
                p = skipWsFrom(p);
            }
            if (p >= e || b[p] == ']') {
                throw syntaxError("Unexpected ']' after ',' in array");
            }
            pos = p;
            state = STATE_ARRAY_VALUE;
        }
    }

    void finishValue() {
        if (state != STATE_ROOT) {
            state = currentIsArray ? STATE_ARRAY_AFTER_VALUE : STATE_OBJECT_AFTER_VALUE;
        }
    }

    void consumeColonSlow() throws IOException {
        skipWs();
        if (pos >= end || buf[pos] != ':') {
            throw syntaxError("Expected ':' after property name");
        }
        pos++;
    }

    void skipWs() {
        int p = pos;
        if (p < end && buf[p] <= ' ') {
            pos = skipWsFrom(p);
        }
    }

    private int skipWsFrom(int p) {
        byte[] b = buf;
        int e = end;
        while (p < e) {
            byte c = b[p];
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                p++;
            } else {
                break;
            }
        }
        return p;
    }

    private boolean isDelimiter(int index) {
        return index >= end || isDelimiterByte(buf[index]);
    }

    private static boolean isDelimiterByte(byte c) {
        return c == ',' || c == '}' || c == ']' || c == ' ' || c == '\n' || c == '\r' || c == '\t';
    }

    private Utf8JsonKeyMatcher loadKeys(Keys keys) {
        if (keys != currentKeys) {
            Utf8JsonKeyMatcher matcher = (Utf8JsonKeyMatcher) KeysSupport.get(keys, JACKSON_KEYS_INDEX)[JacksonKeysProvider.RAW_KEY_MATCHER_INDEX];
            currentKeys = keys;
            currentMatcher = matcher;
            if (keys == pendingRestoredKeys) {
                pendingRestoredKeys = null;
            } else {
                pendingRestoredKeys = null;
                sequentialKeyMatching = !keys.caseInsensitive();
                sequentialKeyIndex = 0;
            }
            return matcher;
        }
        if (pendingRestoredKeys != null) {
            if (keys != pendingRestoredKeys) {
                sequentialKeyMatching = !keys.caseInsensitive();
                sequentialKeyIndex = 0;
            }
            pendingRestoredKeys = null;
        }
        return currentMatcher;
    }

    private void enterObject() {
        if (objectDepth > 0) {
            int slot = objectDepth - 1;
            @Nullable Keys[] savedKeys = savedObjectKeys;
            int[] savedStates = savedObjectKeyStates;
            if (savedKeys == null || savedStates == null) {
                savedKeys = new Keys[8];
                savedStates = new int[8];
                savedObjectKeys = savedKeys;
                savedObjectKeyStates = savedStates;
            } else if (slot >= savedKeys.length) {
                int newLength = savedKeys.length << 1;
                savedKeys = Arrays.copyOf(savedKeys, newLength);
                savedStates = Arrays.copyOf(savedStates, newLength);
                savedObjectKeys = savedKeys;
                savedObjectKeyStates = savedStates;
            }
            savedKeys[slot] = pendingRestoredKeys != null ? pendingRestoredKeys : currentKeys;
            savedStates[slot] = sequentialKeyMatching ? sequentialKeyIndex : -1;
            pendingRestoredKeys = null;
        }
        objectDepth++;
        sequentialKeyIndex = 0;
        if (currentKeys != null) {
            sequentialKeyMatching = !currentKeys.caseInsensitive();
        }
    }

    private void exitObject() {
        if (objectDepth > 0) {
            objectDepth--;
            if (objectDepth > 0 && savedObjectKeys != null && savedObjectKeyStates != null) {
                int slot = objectDepth - 1;
                Keys restored = savedObjectKeys[slot];
                int savedState = savedObjectKeyStates[slot];
                savedObjectKeys[slot] = null;
                pendingRestoredKeys = restored;
                if (savedState >= 0) {
                    sequentialKeyMatching = true;
                    sequentialKeyIndex = savedState;
                } else {
                    sequentialKeyMatching = false;
                    sequentialKeyIndex = 0;
                }
            } else {
                pendingRestoredKeys = null;
            }
        }
    }

    private void pushContainer(boolean isArray) {
        int d = depth;
        if (d < 64) {
            if (d > 0) {
                containerArrayMask = (containerArrayMask << 1) | (currentIsArray ? 1L : 0L);
            }
        } else {
            int slot = d - 64;
            byte[] stack = deepContainerStack;
            if (stack == null) {
                stack = new byte[16];
                deepContainerStack = stack;
            } else if (slot >= stack.length) {
                stack = Arrays.copyOf(stack, stack.length << 1);
                deepContainerStack = stack;
            }
            stack[slot] = (byte) (currentIsArray ? 1 : 0);
        }
        depth = d + 1;
        currentIsArray = isArray;
    }

    private void popContainer() {
        int d = depth - 1;
        depth = d;
        if (d == 0) {
            currentIsArray = false;
            state = STATE_ROOT;
        } else if (d < 64) {
            boolean parentArray = (containerArrayMask & 1L) != 0L;
            containerArrayMask >>>= 1;
            currentIsArray = parentArray;
            state = parentArray ? STATE_ARRAY_AFTER_VALUE : STATE_OBJECT_AFTER_VALUE;
        } else {
            byte[] stack = deepContainerStack;
            boolean parentArray = stack != null && stack[d - 64] != 0;
            currentIsArray = parentArray;
            state = parentArray ? STATE_ARRAY_AFTER_VALUE : STATE_OBJECT_AFTER_VALUE;
        }
    }

    void checkCoercion(int allowedShapes, Target target, Shape shape, @Nullable String invalidValue) throws IOException {
        if ((allowedShapes & shape.bit()) == 0) {
            throw coercionFailure(target, shape, invalidValue);
        }
    }

    IOException coercionFailure(Target target, Shape shape, @Nullable String invalidValue) {
        Coercion coercion = Objects.requireNonNull(CoercionPolicy.coercion(target, shape));
        return createDeserializationException(coercion.message(), shape == Shape.ARRAY ? null : invalidValue);
    }

    JsonSyntaxException syntaxError(String message) {
        if (pos < end && buf[pos] == '/') {
            return new JsonSyntaxException(
                "Unexpected character ('/' (code 47)): maybe a (non-standard) comment? (not recognized as one since Feature 'ALLOW_COMMENTS' not enabled for parser) at byte offset " + pos
            );
        }
        return new JsonSyntaxException(message + " at byte offset " + pos);
    }

    IOException unexpectedToken(JsonToken expected, byte actualByte) {
        if (actualByte == '/') {
            return syntaxError("Unexpected character '/'");
        }
        return createDeserializationException("Unexpected token " + describeToken(actualByte) + ", expected " + expected, null);
    }

    static String describeToken(byte c) {
        return switch (c) {
            case '{' -> "START_OBJECT";
            case '}' -> "END_OBJECT";
            case '[' -> "START_ARRAY";
            case ']' -> "END_ARRAY";
            case '"' -> "VALUE_STRING";
            case 't' -> "VALUE_TRUE";
            case 'f' -> "VALUE_FALSE";
            case 'n' -> "VALUE_NULL";
            case '-', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> "VALUE_NUMBER";
            case 0 -> "EOF";
            default -> "'" + (char) (c & 0xFF) + "'";
        };
    }
}
