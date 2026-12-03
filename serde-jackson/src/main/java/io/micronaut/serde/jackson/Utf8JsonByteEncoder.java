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
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareEncoder;
import io.micronaut.serde.KeysSupport;
import io.micronaut.serde.LimitingStream;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.SerializableString;
import tools.jackson.core.io.NumberOutput;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;

/**
 * Direct UTF-8 JSON {@link KeysAwareEncoder} writing straight into a recycled byte buffer for
 * standard Jackson JSON configuration (compact output with default write features).
 *
 * <p>Avoids per-document {@code JsonGenerator}, {@code IOContext}, {@code JsonWriteContext},
 * {@code ByteArrayBuilder}, and double buffer copy overhead, while writing pre-encoded
 * {@code ,"key":} byte sequences from {@link JacksonKeysProvider}.</p>
 */
@Internal
final class Utf8JsonByteEncoder extends LimitingStream implements KeysAwareEncoder {

    static final byte[] NULL_BYTES = {'n', 'u', 'l', 'l'};

    private static final int JACKSON_KEYS_INDEX = KeysSupport.indexOf(new JacksonKeysProvider());

    private static final byte[] ASCII_ESCAPES = createAsciiEscapes();
    private static final byte[] HEX_UPPER = {
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'A', 'B', 'C', 'D', 'E', 'F'
    };
    private static final byte[] BASE64_ALPHABET = {
        'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I', 'J', 'K', 'L', 'M', 'N', 'O', 'P',
        'Q', 'R', 'S', 'T', 'U', 'V', 'W', 'X', 'Y', 'Z', 'a', 'b', 'c', 'd', 'e', 'f',
        'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n', 'o', 'p', 'q', 'r', 's', 't', 'u', 'v',
        'w', 'x', 'y', 'z', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', '+', '/'
    };
    private static final byte[] QUOTED_NAN = {'"', 'N', 'a', 'N', '"'};
    private static final byte[] QUOTED_POS_INF = {'"', 'I', 'n', 'f', 'i', 'n', 'i', 't', 'y', '"'};
    private static final byte[] QUOTED_NEG_INF = {'"', '-', 'I', 'n', 'f', 'i', 'n', 'i', 't', 'y', '"'};

    private static final int VALUE_PREFIX_NONE = 0;
    private static final int VALUE_PREFIX_ARRAY_FIRST = 1;
    private static final int VALUE_PREFIX_ARRAY_NEXT = 2;

    @Nullable
    private final OutputStream out;
    private byte[] buf;
    private int pos;

    // Bit 0 represents the parent container for depth 1..64; current container flags live in plain fields.
    private long arrayMask;
    private long commaMask;
    private int depth;
    private boolean currentArray;
    private boolean currentComma;
    // 0 = object value or root, 1 = first element of array, 2 = subsequent element of array.
    private int valuePrefix;
    // Lazily allocated stack for nesting depths > 64: bit 0 = isArray, bit 1 = needsComma.
    private byte @Nullable [] deepStack;

    @Nullable
    private Keys currentKeys;
    private byte @Nullable [][] currentEncodedKeys;
    // Per-depth path tracking for RFC 6901 JSON Pointer diagnostics in currentPath().
    private @Nullable Object[] pathKeys = new Object[8];
    private int[] pathIndices = new int[8];

    Utf8JsonByteEncoder(byte[] initialBuffer, RemainingLimits remainingLimits) {
        this(initialBuffer, null, remainingLimits);
    }

    Utf8JsonByteEncoder(byte[] initialBuffer, @Nullable OutputStream out, RemainingLimits remainingLimits) {
        super(remainingLimits);
        this.buf = initialBuffer;
        this.out = out;
    }

    byte[] buffer() {
        return buf;
    }

    byte[] toByteArray() {
        return Arrays.copyOf(buf, pos);
    }

    void flushToOutputStream() throws IOException {
        if (out != null && pos > 0) {
            out.write(buf, 0, pos);
            pos = 0;
        }
    }

    /**
     * Pre-encodes a JSON property name as {@code ,"escapedName":} in UTF-8 bytes so
     * {@link #encodeKey(Keys, int)} can copy from offset 1 for the first entry and offset 0 for
     * subsequent entries.
     */
    static byte[] encodeKeyWithCommaAndColon(String key) {
        int len = key.length();
        byte[] tmp = new byte[len + 4];
        int p = 0;
        tmp[p++] = ',';
        tmp[p++] = '"';
        for (int i = 0; i < len; i++) {
            char c = key.charAt(i);
            if ((char) (c - 0x20) <= 0x5F && c != '"' && c != '\\') {
                if (p + 2 >= tmp.length) {
                    tmp = Arrays.copyOf(tmp, tmp.length + Math.max(16, len - i + 4));
                }
                tmp[p++] = (byte) c;
            } else {
                if (p + 8 >= tmp.length) {
                    tmp = Arrays.copyOf(tmp, tmp.length + Math.max(16, (len - i) * 3 + 8));
                }
                if (c < 0x80) {
                    p = writeAsciiEscape(tmp, p, c);
                } else if (c < 0x800) {
                    tmp[p++] = (byte) (0xC0 | (c >> 6));
                    tmp[p++] = (byte) (0x80 | (c & 0x3F));
                } else if (c >= 0xD800 && c <= 0xDFFF) {
                    if (c <= 0xDBFF && i + 1 < len) {
                        char low = key.charAt(i + 1);
                        if (low >= 0xDC00 && low <= 0xDFFF) {
                            int cp = 0x10000 + ((c - 0xD800) << 10) + (low - 0xDC00);
                            tmp[p++] = (byte) (0xF0 | (cp >> 18));
                            tmp[p++] = (byte) (0x80 | ((cp >> 12) & 0x3F));
                            tmp[p++] = (byte) (0x80 | ((cp >> 6) & 0x3F));
                            tmp[p++] = (byte) (0x80 | (cp & 0x3F));
                            i++;
                            continue;
                        }
                    }
                    p = writeUnicodeEscape(tmp, p, c);
                } else {
                    tmp[p++] = (byte) (0xE0 | (c >> 12));
                    tmp[p++] = (byte) (0x80 | ((c >> 6) & 0x3F));
                    tmp[p++] = (byte) (0x80 | (c & 0x3F));
                }
            }
        }
        if (p + 2 > tmp.length) {
            tmp = Arrays.copyOf(tmp, p + 2);
        }
        tmp[p++] = '"';
        tmp[p++] = ':';
        return p == tmp.length ? tmp : Arrays.copyOf(tmp, p);
    }

    @Override
    public Encoder encodeArray(Argument<?> type) throws IOException {
        increaseDepth();
        int p = pos;
        if (p + 2 > buf.length) {
            ensureCapacity(2);
            p = pos;
        }
        if (valuePrefix == VALUE_PREFIX_ARRAY_NEXT) {
            buf[p++] = ',';
            pathIndices[depth - 1]++;
        }
        buf[p++] = '[';
        pos = p;
        int d = depth;
        if (d < 64) {
            if (d > 0) {
                arrayMask = (arrayMask << 1) | (currentArray ? 1L : 0L);
                commaMask = (commaMask << 1) | (currentComma ? 1L : 0L);
            }
        } else {
            pushDeepContainer();
        }
        if (d >= pathKeys.length) {
            growPathStacks(d);
        }
        pathKeys[d] = null;
        pathIndices[d] = 0;
        depth = d + 1;
        currentArray = true;
        currentComma = false;
        valuePrefix = VALUE_PREFIX_ARRAY_FIRST;
        return this;
    }

    @Override
    public Encoder encodeObject(Argument<?> type) throws IOException {
        increaseDepth();
        int p = pos;
        if (p + 2 > buf.length) {
            ensureCapacity(2);
            p = pos;
        }
        if (valuePrefix == VALUE_PREFIX_ARRAY_NEXT) {
            buf[p++] = ',';
            pathIndices[depth - 1]++;
        }
        buf[p++] = '{';
        pos = p;
        int d = depth;
        if (d < 64) {
            if (d > 0) {
                arrayMask = (arrayMask << 1) | (currentArray ? 1L : 0L);
                commaMask = (commaMask << 1) | (currentComma ? 1L : 0L);
            }
        } else {
            pushDeepContainer();
        }
        if (d >= pathKeys.length) {
            growPathStacks(d);
        }
        pathKeys[d] = null;
        pathIndices[d] = -1;
        depth = d + 1;
        currentArray = false;
        currentComma = false;
        valuePrefix = VALUE_PREFIX_NONE;
        return this;
    }

    @Override
    public void finishStructure() throws IOException {
        int d = depth;
        if (d == 0) {
            throw new IllegalStateException("Not in structure");
        }
        decreaseDepth();
        int p = pos;
        if (p >= buf.length) {
            ensureCapacity(1);
            p = pos;
        }
        buf[p++] = (byte) (currentArray ? ']' : '}');
        pos = p;
        d--;
        depth = d;
        if (d == 0) {
            currentArray = false;
            currentComma = false;
            valuePrefix = VALUE_PREFIX_NONE;
        } else if (d < 64) {
            boolean parentArray = (arrayMask & 1L) != 0L;
            currentArray = parentArray;
            currentComma = (commaMask & 1L) != 0L;
            arrayMask >>>= 1;
            commaMask >>>= 1;
            valuePrefix = parentArray ? VALUE_PREFIX_ARRAY_NEXT : VALUE_PREFIX_NONE;
        } else {
            popDeepContainer(d);
        }
    }

    @Override
    public void close() throws IOException {
        finishStructure();
    }

    @Override
    public String currentPath() {
        int d = depth;
        if (d == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(d * 8);
        for (int i = 0; i < d; i++) {
            Object key = pathKeys[i];
            int idx = pathIndices[i];
            if (key instanceof Keys keys) {
                if (idx >= 0) {
                    SerializableString[] serializableKeys = (SerializableString[]) KeysSupport.get(keys, JACKSON_KEYS_INDEX)[JacksonKeysProvider.SERIALIZABLE_KEYS_INDEX];
                    appendJsonPointerSegment(sb, serializableKeys[idx].getValue());
                }
            } else if (key instanceof String str) {
                appendJsonPointerSegment(sb, str);
            } else if (idx >= 0) {
                sb.append('/').append(idx);
            }
        }
        return sb.toString();
    }

    private static void appendJsonPointerSegment(StringBuilder sb, String segment) {
        sb.append('/');
        int len = segment.length();
        for (int i = 0; i < len; i++) {
            char c = segment.charAt(i);
            if (c == '~') {
                sb.append("~0");
            } else if (c == '/') {
                sb.append("~1");
            } else {
                sb.append(c);
            }
        }
    }

    private void growPathStacks(int requiredIndex) {
        int newLen = Math.max(pathKeys.length << 1, requiredIndex + 1);
        pathKeys = Arrays.copyOf(pathKeys, newLen);
        pathIndices = Arrays.copyOf(pathIndices, newLen);
    }

    @Override
    public void encodeKey(Keys keys, int index) throws IOException {
        if (depth > 0) {
            pathKeys[depth - 1] = keys;
            pathIndices[depth - 1] = index;
        }
        byte[][] encodedKeys = currentEncodedKeys;
        if (keys != currentKeys || encodedKeys == null) {
            encodedKeys = loadEncodedKeys(keys);
        }
        byte[] encoded = encodedKeys[index];
        int len = encoded.length;
        int p = pos;
        if (p + len > buf.length) {
            ensureCapacity(len);
            p = pos;
        }
        if (currentComma) {
            System.arraycopy(encoded, 0, buf, p, len);
            pos = p + len;
        } else {
            currentComma = true;
            int copyLen = len - 1;
            System.arraycopy(encoded, 1, buf, p, copyLen);
            pos = p + copyLen;
        }
    }

    private byte[][] loadEncodedKeys(Keys keys) {
        byte[][] encodedKeys = (byte[][]) KeysSupport.get(keys, JACKSON_KEYS_INDEX)[JacksonKeysProvider.ENCODED_UTF8_KEYS_INDEX];
        currentKeys = keys;
        currentEncodedKeys = encodedKeys;
        return encodedKeys;
    }

    @Override
    public void encodeKey(String key) throws IOException {
        if (depth > 0) {
            pathKeys[depth - 1] = key;
            pathIndices[depth - 1] = -1;
        }
        int len = key.length();
        if (out != null && len + 4 > buf.length) {
            if (pos + 2 > buf.length) {
                ensureCapacity(2);
            }
            if (currentComma) {
                buf[pos++] = ',';
            } else {
                currentComma = true;
            }
            buf[pos++] = '"';
            writeStringSlow(key, 0, len);
            if (pos >= buf.length) {
                ensureCapacity(1);
            }
            buf[pos++] = ':';
            return;
        }
        int p = pos;
        if (p + len + 4 > buf.length) {
            ensureCapacity(len + 4);
            p = pos;
        }
        if (currentComma) {
            buf[p++] = ',';
        } else {
            currentComma = true;
        }
        buf[p++] = '"';
        pos = p;
        writeStringContentsAndQuote(key, len);
        p = pos;
        if (p >= buf.length) {
            ensureCapacity(1);
            p = pos;
        }
        buf[p++] = ':';
        pos = p;
    }

    @Override
    public void encodeString(String value) throws IOException {
        int len = value.length();
        if (out != null && len + 3 > buf.length) {
            if (pos + 2 > buf.length) {
                ensureCapacity(2);
            }
            int vp = valuePrefix;
            if (vp != VALUE_PREFIX_NONE) {
                if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                    buf[pos++] = ',';
                    pathIndices[depth - 1]++;
                } else {
                    valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
                }
            }
            buf[pos++] = '"';
            writeStringSlow(value, 0, len);
            return;
        }
        int p = pos;
        if (p + len + 3 > buf.length) {
            ensureCapacity(len + 3);
            p = pos;
        }
        int vp = valuePrefix;
        if (vp != VALUE_PREFIX_NONE) {
            if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                buf[p++] = ',';
                pathIndices[depth - 1]++;
            } else {
                valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
            }
        }
        byte[] b = buf;
        b[p++] = '"';
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if ((char) (c - 0x20) > 0x5F || c == '"' || c == '\\') {
                pos = p + i;
                writeStringSlow(value, i, len);
                return;
            }
            b[p + i] = (byte) c;
        }
        p += len;
        b[p++] = '"';
        pos = p;
    }

    @Override
    public void encodeBoolean(boolean value) throws IOException {
        int p = pos;
        if (p + 6 > buf.length) {
            ensureCapacity(6);
            p = pos;
        }
        int vp = valuePrefix;
        if (vp != VALUE_PREFIX_NONE) {
            if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                buf[p++] = ',';
                pathIndices[depth - 1]++;
            } else {
                valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
            }
        }
        byte[] b = buf;
        if (value) {
            b[p] = 't';
            b[p + 1] = 'r';
            b[p + 2] = 'u';
            b[p + 3] = 'e';
            pos = p + 4;
        } else {
            b[p] = 'f';
            b[p + 1] = 'a';
            b[p + 2] = 'l';
            b[p + 3] = 's';
            b[p + 4] = 'e';
            pos = p + 5;
        }
    }

    @Override
    public void encodeByte(byte value) throws IOException {
        encodeInt(value);
    }

    @Override
    public void encodeShort(short value) throws IOException {
        encodeInt(value);
    }

    @Override
    public void encodeChar(char value) throws IOException {
        encodeInt(value);
    }

    @Override
    public void encodeInt(int value) throws IOException {
        int p = pos;
        if (p + 12 > buf.length) {
            ensureCapacity(12);
            p = pos;
        }
        int vp = valuePrefix;
        if (vp != VALUE_PREFIX_NONE) {
            if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                buf[p++] = ',';
                pathIndices[depth - 1]++;
            } else {
                valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
            }
        }
        pos = NumberOutput.outputInt(value, buf, p);
    }

    @Override
    public void encodeLong(long value) throws IOException {
        int p = pos;
        if (p + 22 > buf.length) {
            ensureCapacity(22);
            p = pos;
        }
        int vp = valuePrefix;
        if (vp != VALUE_PREFIX_NONE) {
            if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                buf[p++] = ',';
                pathIndices[depth - 1]++;
            } else {
                valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
            }
        }
        pos = NumberOutput.outputLong(value, buf, p);
    }

    @Override
    public void encodeFloat(float value) throws IOException {
        if (!Float.isFinite(value)) {
            writeRawBytes(Float.isNaN(value) ? QUOTED_NAN : (value > 0 ? QUOTED_POS_INF : QUOTED_NEG_INF));
            return;
        }
        writeAsciiToken(Float.toString(value));
    }

    @Override
    public void encodeDouble(double value) throws IOException {
        if (!Double.isFinite(value)) {
            writeRawBytes(Double.isNaN(value) ? QUOTED_NAN : (value > 0 ? QUOTED_POS_INF : QUOTED_NEG_INF));
            return;
        }
        writeAsciiToken(Double.toString(value));
    }

    @Override
    public void encodeBigInteger(BigInteger value) throws IOException {
        writeAsciiToken(value.toString());
    }

    @Override
    public void encodeBigDecimal(BigDecimal value) throws IOException {
        writeAsciiToken(value.toString());
    }

    @Override
    public void encodeBinary(byte[] data) throws IOException {
        int dataLen = data.length;
        int encodedLen = ((dataLen + 2) / 3) * 4;
        if (out != null && encodedLen + 3 > buf.length) {
            encodeBinaryChunked(data, dataLen);
            return;
        }
        int p = pos;
        if (p + encodedLen + 3 > buf.length) {
            ensureCapacity(encodedLen + 3);
            p = pos;
        }
        int vp = valuePrefix;
        if (vp != VALUE_PREFIX_NONE) {
            if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                buf[p++] = ',';
                pathIndices[depth - 1]++;
            } else {
                valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
            }
        }
        byte[] b = buf;
        byte[] alphabet = BASE64_ALPHABET;
        b[p++] = '"';
        int i = 0;
        int endFull = dataLen - 2;
        while (i < endFull) {
            int triple = ((data[i] & 0xFF) << 16) | ((data[i + 1] & 0xFF) << 8) | (data[i + 2] & 0xFF);
            b[p] = alphabet[(triple >>> 18) & 0x3F];
            b[p + 1] = alphabet[(triple >>> 12) & 0x3F];
            b[p + 2] = alphabet[(triple >>> 6) & 0x3F];
            b[p + 3] = alphabet[triple & 0x3F];
            p += 4;
            i += 3;
        }
        int remaining = dataLen - i;
        if (remaining == 1) {
            int v = data[i] & 0xFF;
            b[p] = alphabet[v >>> 2];
            b[p + 1] = alphabet[(v << 4) & 0x3F];
            b[p + 2] = '=';
            b[p + 3] = '=';
            p += 4;
        } else if (remaining == 2) {
            int v = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
            b[p] = alphabet[v >>> 10];
            b[p + 1] = alphabet[(v >>> 4) & 0x3F];
            b[p + 2] = alphabet[(v << 2) & 0x3F];
            b[p + 3] = '=';
            p += 4;
        }
        b[p++] = '"';
        pos = p;
    }

    private void encodeBinaryChunked(byte[] data, int dataLen) throws IOException {
        if (pos + 2 > buf.length) {
            ensureCapacity(2);
        }
        int vp = valuePrefix;
        if (vp != VALUE_PREFIX_NONE) {
            if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                buf[pos++] = ',';
                pathIndices[depth - 1]++;
            } else {
                valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
            }
        }
        buf[pos++] = '"';
        byte[] alphabet = BASE64_ALPHABET;
        int i = 0;
        int endFull = dataLen - 2;
        while (i < endFull) {
            if (pos + 4 > buf.length) {
                ensureCapacity(4);
            }
            byte[] b = buf;
            int p = pos;
            int limit = b.length - 4;
            while (i < endFull && p <= limit) {
                int triple = ((data[i] & 0xFF) << 16) | ((data[i + 1] & 0xFF) << 8) | (data[i + 2] & 0xFF);
                b[p] = alphabet[(triple >>> 18) & 0x3F];
                b[p + 1] = alphabet[(triple >>> 12) & 0x3F];
                b[p + 2] = alphabet[(triple >>> 6) & 0x3F];
                b[p + 3] = alphabet[triple & 0x3F];
                p += 4;
                i += 3;
            }
            pos = p;
        }
        int remaining = dataLen - i;
        if (pos + 5 > buf.length) {
            ensureCapacity(5);
        }
        byte[] b = buf;
        int p = pos;
        if (remaining == 1) {
            int v = data[i] & 0xFF;
            b[p] = alphabet[v >>> 2];
            b[p + 1] = alphabet[(v << 4) & 0x3F];
            b[p + 2] = '=';
            b[p + 3] = '=';
            p += 4;
        } else if (remaining == 2) {
            int v = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
            b[p] = alphabet[v >>> 10];
            b[p + 1] = alphabet[(v >>> 4) & 0x3F];
            b[p + 2] = alphabet[(v << 2) & 0x3F];
            b[p + 3] = '=';
            p += 4;
        }
        b[p++] = '"';
        pos = p;
    }

    @Override
    public void encodeNull() throws IOException {
        int p = pos;
        if (p + 5 > buf.length) {
            ensureCapacity(5);
            p = pos;
        }
        int vp = valuePrefix;
        if (vp != VALUE_PREFIX_NONE) {
            if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                buf[p++] = ',';
                pathIndices[depth - 1]++;
            } else {
                valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
            }
        }
        byte[] b = buf;
        b[p] = 'n';
        b[p + 1] = 'u';
        b[p + 2] = 'l';
        b[p + 3] = 'l';
        pos = p + 4;
    }

    private void writeRawBytes(byte[] raw) throws IOException {
        int len = raw.length;
        int p = pos;
        if (p + len + 1 > buf.length) {
            ensureCapacity(len + 1);
            p = pos;
        }
        int vp = valuePrefix;
        if (vp != VALUE_PREFIX_NONE) {
            if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                buf[p++] = ',';
                pathIndices[depth - 1]++;
            } else {
                valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
            }
        }
        System.arraycopy(raw, 0, buf, p, len);
        pos = p + len;
    }

    private void writeAsciiToken(String token) throws IOException {
        int len = token.length();
        int p = pos;
        if (p + len + 1 > buf.length) {
            ensureCapacity(len + 1);
            p = pos;
        }
        int vp = valuePrefix;
        if (vp != VALUE_PREFIX_NONE) {
            if (vp == VALUE_PREFIX_ARRAY_NEXT) {
                buf[p++] = ',';
                pathIndices[depth - 1]++;
            } else {
                valuePrefix = VALUE_PREFIX_ARRAY_NEXT;
            }
        }
        byte[] b = buf;
        for (int i = 0; i < len; i++) {
            b[p + i] = (byte) token.charAt(i);
        }
        pos = p + len;
    }

    private void writeStringContentsAndQuote(String value, int len) throws IOException {
        int p = pos;
        byte[] b = buf;
        for (int i = 0; i < len; i++) {
            char c = value.charAt(i);
            if ((char) (c - 0x20) > 0x5F || c == '"' || c == '\\') {
                pos = p + i;
                writeStringSlow(value, i, len);
                return;
            }
            b[p + i] = (byte) c;
        }
        p += len;
        b[p++] = '"';
        pos = p;
    }

    private void writeStringSlow(String value, int start, int len) throws IOException {
        byte[] escapes = ASCII_ESCAPES;
        for (int i = start; i < len; i++) {
            char c = value.charAt(i);
            if ((c & 0xFF80) == 0 && escapes[c] == 0) {
                if (pos >= buf.length) {
                    ensureCapacity(Math.min(len - i + 1, 256));
                }
                buf[pos++] = (byte) c;
            } else if (c < 0x80) {
                if (pos + 6 > buf.length) {
                    ensureCapacity(6);
                }
                pos = writeAsciiEscape(buf, pos, c);
            } else if (c < 0x800) {
                if (pos + 2 > buf.length) {
                    ensureCapacity(2);
                }
                byte[] b = buf;
                int p = pos;
                b[p] = (byte) (0xC0 | (c >> 6));
                b[p + 1] = (byte) (0x80 | (c & 0x3F));
                pos = p + 2;
            } else if (c >= 0xD800 && c <= 0xDFFF) {
                if (c <= 0xDBFF && i + 1 < len) {
                    char low = value.charAt(i + 1);
                    if (low >= 0xDC00 && low <= 0xDFFF) {
                        if (pos + 4 > buf.length) {
                            ensureCapacity(4);
                        }
                        int cp = 0x10000 + ((c - 0xD800) << 10) + (low - 0xDC00);
                        byte[] b = buf;
                        int p = pos;
                        b[p] = (byte) (0xF0 | (cp >> 18));
                        b[p + 1] = (byte) (0x80 | ((cp >> 12) & 0x3F));
                        b[p + 2] = (byte) (0x80 | ((cp >> 6) & 0x3F));
                        b[p + 3] = (byte) (0x80 | (cp & 0x3F));
                        pos = p + 4;
                        i++;
                        continue;
                    }
                }
                if (pos + 6 > buf.length) {
                    ensureCapacity(6);
                }
                pos = writeUnicodeEscape(buf, pos, c);
            } else {
                writeThreeByteUtf8(c);
            }
        }
        if (pos >= buf.length) {
            ensureCapacity(1);
        }
        buf[pos++] = '"';
    }

    private void writeThreeByteUtf8(char c) throws IOException {
        if (pos + 3 > buf.length) {
            ensureCapacity(3);
        }
        byte[] b = buf;
        int p = pos;
        b[p] = (byte) (0xE0 | (c >> 12));
        b[p + 1] = (byte) (0x80 | ((c >> 6) & 0x3F));
        b[p + 2] = (byte) (0x80 | (c & 0x3F));
        pos = p + 3;
    }

    private static int writeUnicodeEscape(byte[] b, int p, char c) {
        b[p] = '\\';
        b[p + 1] = 'u';
        b[p + 2] = HEX_UPPER[(c >>> 12) & 0xF];
        b[p + 3] = HEX_UPPER[(c >>> 8) & 0xF];
        b[p + 4] = HEX_UPPER[(c >>> 4) & 0xF];
        b[p + 5] = HEX_UPPER[c & 0xF];
        return p + 6;
    }

    private static int writeAsciiEscape(byte[] b, int p, char c) {
        byte esc = ASCII_ESCAPES[c];
        b[p++] = '\\';
        if (esc > 0) {
            b[p++] = esc;
        } else {
            b[p++] = 'u';
            b[p++] = '0';
            b[p++] = '0';
            b[p++] = HEX_UPPER[(c >> 4) & 0xF];
            b[p++] = HEX_UPPER[c & 0xF];
        }
        return p;
    }

    private void ensureCapacity(int additional) throws IOException {
        if (out != null) {
            if (pos > 0) {
                out.write(buf, 0, pos);
                pos = 0;
            }
            if (additional > buf.length) {
                int newLen = Math.max(buf.length << 1, additional);
                buf = new byte[newLen];
            }
            return;
        }
        int needed = pos + additional;
        if (needed < 0) {
            throw new OutOfMemoryError("JSON output buffer size overflow");
        }
        int newLen = buf.length << 1;
        if (newLen < needed || newLen < 0) {
            newLen = needed + (needed >> 2);
            if (newLen < needed) {
                newLen = needed;
            }
        }
        buf = Arrays.copyOf(buf, newLen);
    }

    private void pushDeepContainer() {
        int slot = depth - 64;
        byte[] stack = deepStack;
        if (stack == null) {
            stack = new byte[16];
            deepStack = stack;
        } else if (slot >= stack.length) {
            stack = Arrays.copyOf(stack, stack.length << 1);
            deepStack = stack;
        }
        stack[slot] = (byte) ((currentArray ? 1 : 0) | (currentComma ? 2 : 0));
    }

    private void popDeepContainer(int newDepth) {
        byte[] stack = deepStack;
        int entry = stack != null ? stack[newDepth - 64] : 0;
        boolean parentArray = (entry & 1) != 0;
        currentArray = parentArray;
        currentComma = (entry & 2) != 0;
        valuePrefix = parentArray ? VALUE_PREFIX_ARRAY_NEXT : VALUE_PREFIX_NONE;
    }

    private static byte[] createAsciiEscapes() {
        byte[] escapes = new byte[128];
        for (int i = 0; i < 32; i++) {
            escapes[i] = -1; // unicode hex escape
        }
        escapes['"'] = '"';
        escapes['\\'] = '\\';
        escapes['\b'] = 'b';
        escapes['\f'] = 'f';
        escapes['\n'] = 'n';
        escapes['\r'] = 'r';
        escapes['\t'] = 't';
        return escapes;
    }
}
