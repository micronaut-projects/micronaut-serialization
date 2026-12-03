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
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.config.CoercionPolicy.Shape;
import io.micronaut.serde.config.CoercionPolicy.Target;
import io.micronaut.serde.exceptions.NullValueSerdeException;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonToken;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Extended decoding helpers ({@link BigInteger}, {@link BigDecimal}, {@link Number}, arbitrary
 * objects, and {@link JsonNode}) for {@link Utf8JsonByteDecoder}.
 */
@Internal
final class Utf8JsonExtendedDecoder {

    private static final int MIN_BYTE_I = -128;
    private static final int MAX_BYTE_I = 255;

    private Utf8JsonExtendedDecoder() {
    }

    static @Nullable Byte decodeByteInternal(Utf8JsonByteDecoder dec, boolean nullable) throws IOException {
        dec.prepareValue();
        int p = dec.pos;
        if (p >= dec.end) {
            throw dec.syntaxError("Unexpected end-of-input");
        }
        byte c = dec.buf[p];
        if (c == 'n') {
            dec.consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NULL);
        }
        if (c == 't' || c == 'f') {
            boolean bVal = dec.consumeBooleanLiteral();
            if ((dec.integerShapes & Shape.BOOLEAN.bit()) == 0) {
                throw dec.coercionFailure(Target.INTEGER, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return (byte) (bVal ? 1 : 0);
        }
        if (c == '[') {
            dec.checkCoercion(dec.integerShapes, Target.INTEGER, Shape.ARRAY, null);
            if (dec.beginUnwrapArray()) {
                byte unwrapped = dec.decodeByte();
                if (dec.endUnwrapArray()) {
                    return unwrapped;
                }
                throw dec.createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw dec.unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            int val = dec.decodeInt();
            if (val < MIN_BYTE_I || val > MAX_BYTE_I) {
                throw dec.createDeserializationException("Numeric value (" + val + ") out of range of Java byte", val);
            }
            return (byte) val;
        }
        if (c == '"') {
            String str = dec.readStringAfterOpenQuote(p + 1, true);
            if ((dec.integerShapes & Shape.STRING.bit()) == 0) {
                throw dec.coercionFailure(Target.INTEGER, Shape.STRING, str);
            }
            throw dec.createDeserializationException("Current token (VALUE_STRING) not numeric, can not use numeric value accessors", str);
        }
        throw dec.unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
    }

    static @Nullable Short decodeShortInternal(Utf8JsonByteDecoder dec, boolean nullable) throws IOException {
        dec.prepareValue();
        int p = dec.pos;
        if (p >= dec.end) {
            throw dec.syntaxError("Unexpected end-of-input");
        }
        byte c = dec.buf[p];
        if (c == 'n') {
            dec.consumeNullLiteral();
            if (nullable) {
                return null;
            }
            throw NullValueSerdeException.unexpectedToken(JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NULL);
        }
        if (c == 't' || c == 'f') {
            boolean bVal = dec.consumeBooleanLiteral();
            if ((dec.integerShapes & Shape.BOOLEAN.bit()) == 0) {
                throw dec.coercionFailure(Target.INTEGER, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return (short) (bVal ? 1 : 0);
        }
        if (c == '[') {
            dec.checkCoercion(dec.integerShapes, Target.INTEGER, Shape.ARRAY, null);
            if (dec.beginUnwrapArray()) {
                short unwrapped = dec.decodeShort();
                if (dec.endUnwrapArray()) {
                    return unwrapped;
                }
                throw dec.createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw dec.unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            int val = dec.decodeInt();
            if (val < Short.MIN_VALUE || val > Short.MAX_VALUE) {
                throw dec.createDeserializationException("Numeric value (" + val + ") out of range of Java short", val);
            }
            return (short) val;
        }
        if (c == '"') {
            String str = dec.readStringAfterOpenQuote(p + 1, true);
            if ((dec.integerShapes & Shape.STRING.bit()) == 0) {
                throw dec.coercionFailure(Target.INTEGER, Shape.STRING, str);
            }
            throw dec.createDeserializationException("Current token (VALUE_STRING) not numeric, can not use numeric value accessors", str);
        }
        throw dec.unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
    }

    static @Nullable BigInteger decodeBigIntegerNullable(Utf8JsonByteDecoder dec) throws IOException {
        dec.prepareValue();
        int p = dec.pos;
        if (p >= dec.end) {
            throw dec.syntaxError("Unexpected end-of-input");
        }
        byte c = dec.buf[p];
        if (c == '-' || (c >= '0' && c <= '9')) {
            int start = p;
            boolean isFloat = dec.scanNumberEnd();
            int rawLen = dec.pos - start;
            if (isFloat) {
                dec.streamReadConstraints.validateFPLength(rawLen);
            } else {
                dec.streamReadConstraints.validateIntegerLength(rawLen);
            }
            String raw = new String(dec.buf, start, rawLen, StandardCharsets.ISO_8859_1);
            if (isFloat) {
                if ((dec.integerShapes & Shape.FLOAT_NUMBER.bit()) == 0) {
                    throw dec.coercionFailure(Target.INTEGER, Shape.FLOAT_NUMBER, raw);
                }
                dec.finishValue();
                BigDecimal bd = new BigDecimal(raw);
                dec.streamReadConstraints.validateBigIntegerScale(bd.scale());
                return bd.toBigInteger();
            }
            dec.finishValue();
            return new BigInteger(raw);
        }
        if (c == 'n') {
            dec.consumeNullLiteral();
            return null;
        }
        if (c == '"') {
            String str = dec.readStringAfterOpenQuote(p + 1, true);
            if ((dec.integerShapes & Shape.STRING.bit()) == 0) {
                throw dec.coercionFailure(Target.INTEGER, Shape.STRING, str);
            }
            try {
                return new BigInteger(str);
            } catch (NumberFormatException e) {
                throw dec.createDeserializationException("Unable to coerce string to integer", str);
            }
        }
        if (c == 't' || c == 'f') {
            boolean bVal = dec.consumeBooleanLiteral();
            if ((dec.integerShapes & Shape.BOOLEAN.bit()) == 0) {
                throw dec.coercionFailure(Target.INTEGER, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return bVal ? BigInteger.ONE : BigInteger.ZERO;
        }
        if (c == '[') {
            dec.checkCoercion(dec.integerShapes, Target.INTEGER, Shape.ARRAY, null);
            if (dec.beginUnwrapArray()) {
                BigInteger unwrapped = dec.decodeBigInteger();
                if (dec.endUnwrapArray()) {
                    return unwrapped;
                }
                throw dec.createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw dec.unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
        }
        throw dec.unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
    }

    static @Nullable BigDecimal decodeBigDecimalNullable(Utf8JsonByteDecoder dec) throws IOException {
        dec.prepareValue();
        int p = dec.pos;
        if (p >= dec.end) {
            throw dec.syntaxError("Unexpected end-of-input");
        }
        byte c = dec.buf[p];
        if (c == '-' || (c >= '0' && c <= '9')) {
            int start = p;
            boolean isFloat = dec.scanNumberEnd();
            int rawLen = dec.pos - start;
            if (isFloat) {
                dec.streamReadConstraints.validateFPLength(rawLen);
            } else {
                dec.streamReadConstraints.validateIntegerLength(rawLen);
            }
            String raw = new String(dec.buf, start, rawLen, StandardCharsets.ISO_8859_1);
            dec.finishValue();
            return new BigDecimal(raw);
        }
        if (c == 'n') {
            dec.consumeNullLiteral();
            return null;
        }
        if (c == '"') {
            String str = dec.readStringAfterOpenQuote(p + 1, true);
            if ((dec.decimalShapes & Shape.STRING.bit()) == 0) {
                throw dec.coercionFailure(Target.DECIMAL, Shape.STRING, str);
            }
            try {
                return new BigDecimal(str);
            } catch (NumberFormatException e) {
                throw dec.createDeserializationException("Unable to coerce string to BigDecimal", str);
            }
        }
        if (c == 't' || c == 'f') {
            boolean bVal = dec.consumeBooleanLiteral();
            if ((dec.decimalShapes & Shape.BOOLEAN.bit()) == 0) {
                throw dec.coercionFailure(Target.DECIMAL, Shape.BOOLEAN, bVal ? "true" : "false");
            }
            return bVal ? BigDecimal.ONE : BigDecimal.ZERO;
        }
        if (c == '[') {
            dec.checkCoercion(dec.decimalShapes, Target.DECIMAL, Shape.ARRAY, null);
            if (dec.beginUnwrapArray()) {
                BigDecimal unwrapped = dec.decodeBigDecimal();
                if (dec.endUnwrapArray()) {
                    return unwrapped;
                }
                throw dec.createDeserializationException("Expected one string, but got array of multiple values", null);
            }
            throw dec.unexpectedToken(JsonToken.VALUE_NUMBER_FLOAT, c);
        }
        throw dec.unexpectedToken(JsonToken.VALUE_NUMBER_FLOAT, c);
    }

    static Number decodeNumber(Utf8JsonByteDecoder dec) throws IOException {
        dec.prepareValue();
        int p = dec.pos;
        if (p >= dec.end) {
            throw dec.syntaxError("Unexpected end-of-input");
        }
        byte c = dec.buf[p];
        if (c == '"') {
            return dec.decodeBigDecimal();
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            return decodeBestNumber(dec);
        }
        throw dec.unexpectedToken(JsonToken.VALUE_NUMBER_INT, c);
    }

    static @Nullable Object decodeArbitrary(Utf8JsonByteDecoder dec) throws IOException {
        dec.prepareValue();
        int p = dec.pos;
        if (p >= dec.end) {
            throw dec.syntaxError("Unexpected end-of-input");
        }
        byte c = dec.buf[p];
        return switch (c) {
            case '{' -> decodeArbitraryObject(dec);
            case '[' -> decodeArbitraryArray(dec);
            case '"' -> dec.readStringAfterOpenQuote(p + 1, true);
            case 't', 'f' -> dec.consumeBooleanLiteral();
            case 'n' -> {
                dec.consumeNullLiteral();
                yield null;
            }
            case '-', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> decodeBestNumber(dec);
            default -> {
                if (c == '/') {
                    throw dec.syntaxError("Unexpected character '/'");
                }
                throw dec.createDeserializationException("Unexpected token " + Utf8JsonByteDecoder.describeToken(c) + ", expected value", null);
            }
        };
    }

    private static Map<String, @Nullable Object> decodeArbitraryObject(Utf8JsonByteDecoder dec) throws IOException {
        dec.decodeObject();
        Map<String, @Nullable Object> map = new LinkedHashMap<>();
        while (true) {
            String key = dec.decodeKey();
            if (key == null) {
                break;
            }
            map.put(key, decodeArbitrary(dec));
        }
        dec.finishStructure();
        return map;
    }

    private static List<@Nullable Object> decodeArbitraryArray(Utf8JsonByteDecoder dec) throws IOException {
        dec.decodeArray();
        List<@Nullable Object> list = new ArrayList<>();
        while (dec.hasNextArrayValue()) {
            list.add(decodeArbitrary(dec));
        }
        dec.finishStructure();
        return list;
    }

    static JsonNode decodeNode(Utf8JsonByteDecoder dec) throws IOException {
        dec.prepareValue();
        int p = dec.pos;
        if (p >= dec.end) {
            throw dec.syntaxError("Unexpected end-of-input");
        }
        byte c = dec.buf[p];
        return switch (c) {
            case '{' -> {
                dec.decodeObject();
                Map<String, JsonNode> map = new LinkedHashMap<>();
                while (true) {
                    String key = dec.decodeKey();
                    if (key == null) {
                        break;
                    }
                    map.put(key, decodeNode(dec));
                }
                dec.finishStructure();
                yield JsonNode.createObjectNode(map);
            }
            case '[' -> {
                dec.decodeArray();
                List<JsonNode> list = new ArrayList<>();
                while (dec.hasNextArrayValue()) {
                    list.add(decodeNode(dec));
                }
                dec.finishStructure();
                yield JsonNode.createArrayNode(list);
            }
            case '"' -> JsonNode.createStringNode(dec.readStringAfterOpenQuote(p + 1, true));
            case 't', 'f' -> JsonNode.createBooleanNode(dec.consumeBooleanLiteral());
            case 'n' -> {
                dec.consumeNullLiteral();
                yield JsonNode.nullNode();
            }
            case '-', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> decodeBestNumberNode(dec);
            default -> {
                if (c == '/') {
                    throw dec.syntaxError("Unexpected character '/'");
                }
                throw dec.createDeserializationException("Unexpected token " + Utf8JsonByteDecoder.describeToken(c) + ", expected value", null);
            }
        };
    }

    private static Number decodeBestNumber(Utf8JsonByteDecoder dec) throws IOException {
        int start = dec.pos;
        boolean isFloat = dec.scanNumberEnd();
        int rawLen = dec.pos - start;
        if (isFloat) {
            dec.streamReadConstraints.validateFPLength(rawLen);
        } else {
            dec.streamReadConstraints.validateIntegerLength(rawLen);
        }
        String raw = new String(dec.buf, start, rawLen, StandardCharsets.ISO_8859_1);
        dec.finishValue();
        if (isFloat) {
            return Double.valueOf(raw);
        }
        int len = raw.length();
        if (len <= 9 || (len == 10 && raw.charAt(0) == '-')) {
            return Integer.valueOf(raw);
        }
        try {
            long l = Long.parseLong(raw);
            if (l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE) {
                return (int) l;
            }
            return l;
        } catch (NumberFormatException e) {
            return new BigInteger(raw);
        }
    }

    private static JsonNode decodeBestNumberNode(Utf8JsonByteDecoder dec) throws IOException {
        Number n = decodeBestNumber(dec);
        if (n instanceof Integer i) {
            return JsonNode.createNumberNode(i);
        }
        if (n instanceof Long l) {
            return JsonNode.createNumberNode(l);
        }
        if (n instanceof Double d) {
            return JsonNode.createNumberNode(d);
        }
        if (n instanceof BigInteger bi) {
            return JsonNode.createNumberNode(bi);
        }
        return JsonNode.createNumberNode(new BigDecimal(n.toString()));
    }

    static void skipValueRaw(Utf8JsonByteDecoder dec) throws IOException {
        if (dec.pos >= dec.end) {
            throw dec.syntaxError("Unexpected end-of-input");
        }
        byte c = dec.buf[dec.pos];
        switch (c) {
            case '"' -> Utf8JsonStringEscapes.skipString(dec, dec.pos + 1);
            case '{' -> skipObject(dec);
            case '[' -> skipArray(dec);
            case 't' -> dec.consumeTrueLiteralRaw();
            case 'f' -> dec.consumeFalseLiteralRaw();
            case 'n' -> dec.consumeNullLiteralRaw();
            case '-', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> dec.scanNumberEnd();
            default -> throw dec.syntaxError("Unexpected character " + Utf8JsonByteDecoder.describeToken(c));
        }
    }

    private static void skipObject(Utf8JsonByteDecoder dec) throws IOException {
        dec.stepIn();
        dec.pos++; // '{'
        dec.skipWs();
        if (dec.pos < dec.end && dec.buf[dec.pos] == '}') {
            dec.pos++;
            dec.stepOut();
            return;
        }
        while (true) {
            if (dec.pos >= dec.end || dec.buf[dec.pos] != '"') {
                throw dec.syntaxError("Expected property name in object");
            }
            Utf8JsonStringEscapes.skipString(dec, dec.pos + 1);
            dec.consumeColonSlow();
            dec.skipWs();
            skipValueRaw(dec);
            dec.skipWs();
            if (dec.pos >= dec.end) {
                throw dec.syntaxError("Unexpected end-of-input in object");
            }
            byte c = dec.buf[dec.pos];
            if (c == '}') {
                dec.pos++;
                dec.stepOut();
                return;
            }
            if (c != ',') {
                throw dec.syntaxError("Expected ',' or '}' in object");
            }
            dec.pos++;
            dec.skipWs();
        }
    }

    private static void skipArray(Utf8JsonByteDecoder dec) throws IOException {
        dec.stepIn();
        dec.pos++; // '['
        dec.skipWs();
        if (dec.pos < dec.end && dec.buf[dec.pos] == ']') {
            dec.pos++;
            dec.stepOut();
            return;
        }
        while (true) {
            skipValueRaw(dec);
            dec.skipWs();
            if (dec.pos >= dec.end) {
                throw dec.syntaxError("Unexpected end-of-input in array");
            }
            byte c = dec.buf[dec.pos];
            if (c == ']') {
                dec.pos++;
                dec.stepOut();
                return;
            }
            if (c != ',') {
                throw dec.syntaxError("Expected ',' or ']' in array");
            }
            dec.pos++;
            dec.skipWs();
        }
    }
}
