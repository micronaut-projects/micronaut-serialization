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
import org.jspecify.annotations.Nullable;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Matches JSON object property names directly against raw UTF-8 byte slices without allocating
 * intermediate {@link String} instances for known keys.
 */
@Internal
final class Utf8JsonKeyMatcher {

    static final VarHandle LONG_LE = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

    static final Utf8JsonKeyMatcher EMPTY = new Utf8JsonKeyMatcher(
        new byte[0][],
        new long[0],
        new long[0],
        new long[0],
        new long[0],
        new int[0],
        false,
        true,
        new byte[4][],
        new int[4],
        3
    );

    static final int FALLBACK_STRING_MATCH = -2;

    final byte[] @Nullable [] keyBytes;
    final long[] seqWord0;
    final long[] seqMask0;
    final long[] seqWord1;
    final long[] seqMask1;
    final int[] seqTotalLen;
    final boolean caseInsensitive;
    private final boolean allAscii;
    private final byte[] @Nullable [] tableKeys;
    private final int[] tableIndices;
    private final int mask;

    private Utf8JsonKeyMatcher(byte[] @Nullable [] keyBytes,
                               long[] seqWord0,
                               long[] seqMask0,
                               long[] seqWord1,
                               long[] seqMask1,
                               int[] seqTotalLen,
                               boolean caseInsensitive,
                               boolean allAscii,
                               byte[] @Nullable [] tableKeys,
                               int[] tableIndices,
                               int mask) {
        this.keyBytes = keyBytes;
        this.seqWord0 = seqWord0;
        this.seqMask0 = seqMask0;
        this.seqWord1 = seqWord1;
        this.seqMask1 = seqMask1;
        this.seqTotalLen = seqTotalLen;
        this.caseInsensitive = caseInsensitive;
        this.allAscii = allAscii;
        this.tableKeys = tableKeys;
        this.tableIndices = tableIndices;
        this.mask = mask;
    }

    static Utf8JsonKeyMatcher create(List<String> keys, boolean caseInsensitive) {
        int size = keys.size();
        if (size == 0) {
            return EMPTY;
        }
        byte[] @Nullable [] rawKeys = new byte[size][];
        long[] seqWord0 = new long[size];
        long[] seqMask0 = new long[size];
        long[] seqWord1 = new long[size];
        long[] seqMask1 = new long[size];
        int[] seqTotalLen = new int[size];
        boolean ascii = true;
        for (int i = 0; i < size; i++) {
            byte[] bytes = keys.get(i).getBytes(StandardCharsets.UTF_8);
            boolean requiresEscape = false;
            for (byte b : bytes) {
                if (b < 0) {
                    ascii = false;
                } else if (b < 0x20 || b == '"' || b == '\\') {
                    requiresEscape = true;
                }
            }
            if (requiresEscape) {
                // Keys requiring JSON escaping cannot be matched directly against raw JSON source bytes.
                rawKeys[i] = null;
                seqTotalLen[i] = -1;
                continue;
            }
            rawKeys[i] = bytes;
            int total = bytes.length + 2; // key + '"' + ':'
            if (total <= 16) {
                seqTotalLen[i] = total;
                byte[] padded = new byte[16];
                System.arraycopy(bytes, 0, padded, 0, bytes.length);
                padded[bytes.length] = '"';
                padded[bytes.length + 1] = ':';
                seqWord0[i] = (long) LONG_LE.get(padded, 0);
                if (total <= 8) {
                    seqMask0[i] = total == 8 ? -1L : (1L << (total << 3)) - 1L;
                } else {
                    seqMask0[i] = -1L;
                    seqWord1[i] = (long) LONG_LE.get(padded, 8);
                    int rem = total - 8;
                    seqMask1[i] = rem == 8 ? -1L : (1L << (rem << 3)) - 1L;
                }
            } else {
                seqTotalLen[i] = -1;
            }
        }

        int tableSize = 4;
        int minCapacity = size * 2;
        while (tableSize < minCapacity && tableSize > 0) {
            tableSize <<= 1;
        }
        int mask = tableSize - 1;
        byte[][] tableKeys = new byte[tableSize][];
        int[] tableIndices = new int[tableSize];

        for (int i = 0; i < size; i++) {
            byte[] raw = rawKeys[i];
            if (raw == null) {
                continue;
            }
            byte[] stored = (caseInsensitive && ascii) ? toLowerAscii(raw) : raw;
            int slot = hash(stored, 0, stored.length, false) & mask;
            while (tableKeys[slot] != null) {
                if (Arrays.equals(tableKeys[slot], stored)) {
                    // First occurrence wins, matching KeysSupport.DefaultKeys.
                    stored = null;
                    break;
                }
                slot = (slot + 1) & mask;
            }
            if (stored != null) {
                tableKeys[slot] = stored;
                tableIndices[slot] = i;
            }
        }
        return new Utf8JsonKeyMatcher(
            rawKeys,
            seqWord0,
            seqMask0,
            seqWord1,
            seqMask1,
            seqTotalLen,
            caseInsensitive,
            ascii,
            tableKeys,
            tableIndices,
            mask
        );
    }

    /**
     * Checks whether {@code buf[start..]} matches {@code keyBytes[seqIndex]} immediately followed
     * by a closing quote {@code '"'}.
     *
     * @return The matched key byte length, or {@code -1} on mismatch
     */
    int matchSequential(byte[] buf, int start, int end, int seqIndex) {
        if (seqIndex >= keyBytes.length) {
            return -1;
        }
        byte[] expected = keyBytes[seqIndex];
        if (expected == null) {
            return -1;
        }
        int klen = expected.length;
        int closePos = start + klen;
        if (closePos < end && buf[closePos] == '"' && Arrays.equals(buf, start, closePos, expected, 0, klen)) {
            return klen;
        }
        return -1;
    }

    /**
     * Matches an unescaped raw UTF-8 key slice {@code buf[start..start+len)}.
     *
     * @return Matched key index {@code >= 0}, {@code -1} if unknown, or {@link #FALLBACK_STRING_MATCH}
     *         when non-ASCII case-insensitive folding is required
     */
    int matchRaw(byte[] buf, int start, int len, boolean sliceAscii) {
        if (caseInsensitive && (!allAscii || !sliceAscii)) {
            return FALLBACK_STRING_MATCH;
        }
        int slot = hash(buf, start, len, caseInsensitive) & mask;
        byte[] @Nullable [] keys = tableKeys;
        while (true) {
            byte[] candidate = keys[slot];
            if (candidate == null) {
                return -1;
            }
            if (candidate.length == len) {
                if (caseInsensitive) {
                    if (equalsLowerAscii(candidate, buf, start, len)) {
                        return tableIndices[slot];
                    }
                } else if (Arrays.equals(candidate, 0, len, buf, start, start + len)) {
                    return tableIndices[slot];
                }
            }
            slot = (slot + 1) & mask;
        }
    }

    private static byte[] toLowerAscii(byte[] src) {
        byte[] out = new byte[src.length];
        for (int i = 0; i < src.length; i++) {
            byte b = src[i];
            out[i] = (b >= 'A' && b <= 'Z') ? (byte) (b + 32) : b;
        }
        return out;
    }

    private static boolean equalsLowerAscii(byte[] lowerKey, byte[] buf, int start, int len) {
        for (int i = 0; i < len; i++) {
            byte b = buf[start + i];
            if (b >= 'A' && b <= 'Z') {
                b = (byte) (b + 32);
            }
            if (lowerKey[i] != b) {
                return false;
            }
        }
        return true;
    }

    private static int hash(byte[] buf, int start, int len, boolean lowerAscii) {
        int h = 0x811c9dc5;
        int end = start + len;
        if (lowerAscii) {
            for (int i = start; i < end; i++) {
                byte b = buf[i];
                if (b >= 'A' && b <= 'Z') {
                    b = (byte) (b + 32);
                }
                h ^= (b & 0xFF);
                h *= 0x01000193;
            }
        } else {
            for (int i = start; i < end; i++) {
                h ^= (buf[i] & 0xFF);
                h *= 0x01000193;
            }
        }
        h ^= h >>> 16;
        return h;
    }
}
