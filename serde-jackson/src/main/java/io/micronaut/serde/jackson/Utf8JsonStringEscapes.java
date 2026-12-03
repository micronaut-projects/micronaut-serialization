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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Cold-path UTF-8 validation and JSON escape string decoding/skipping helpers for
 * {@link Utf8JsonByteDecoder}.
 */
@Internal
final class Utf8JsonStringEscapes {

    private Utf8JsonStringEscapes() {
    }

    /**
     * Validates a multi-byte UTF-8 sequence starting at {@code b[p]} (where {@code b[p] < 0})
     * per RFC 3629 (rejecting overlong encodings, UTF-16 surrogates, out-of-range code points,
     * truncated sequences, and invalid continuation bytes).
     *
     * @return The index immediately after the validated UTF-8 sequence
     */
    static int validateUtf8Sequence(Utf8JsonByteDecoder dec, byte[] b, int p, int e) throws IOException {
        int b0 = b[p] & 0xFF;
        if (b0 >= 0xC2 && b0 <= 0xDF) {
            if (p + 1 >= e) {
                dec.pos = p;
                throw dec.syntaxError("Truncated 2-byte UTF-8 sequence");
            }
            if ((b[p + 1] & 0xC0) != 0x80) {
                dec.pos = p + 1;
                throw dec.syntaxError("Invalid UTF-8 continuation byte");
            }
            return p + 2;
        }
        if (b0 >= 0xE0 && b0 <= 0xEF) {
            if (p + 2 >= e) {
                dec.pos = p;
                throw dec.syntaxError("Truncated 3-byte UTF-8 sequence");
            }
            int b1 = b[p + 1] & 0xFF;
            int b2 = b[p + 2] & 0xFF;
            if ((b1 & 0xC0) != 0x80 || (b2 & 0xC0) != 0x80) {
                dec.pos = p + 1;
                throw dec.syntaxError("Invalid UTF-8 continuation byte");
            }
            if ((b0 == 0xE0 && b1 < 0xA0) || (b0 == 0xED && b1 >= 0xA0)) {
                dec.pos = p;
                throw dec.syntaxError("Invalid 3-byte UTF-8 sequence (overlong or surrogate)");
            }
            return p + 3;
        }
        if (b0 >= 0xF0 && b0 <= 0xF4) {
            if (p + 3 >= e) {
                dec.pos = p;
                throw dec.syntaxError("Truncated 4-byte UTF-8 sequence");
            }
            int b1 = b[p + 1] & 0xFF;
            int b2 = b[p + 2] & 0xFF;
            int b3 = b[p + 3] & 0xFF;
            if ((b1 & 0xC0) != 0x80 || (b2 & 0xC0) != 0x80 || (b3 & 0xC0) != 0x80) {
                dec.pos = p + 1;
                throw dec.syntaxError("Invalid UTF-8 continuation byte");
            }
            if ((b0 == 0xF0 && b1 < 0x90) || (b0 == 0xF4 && b1 > 0x8F)) {
                dec.pos = p;
                throw dec.syntaxError("Invalid 4-byte UTF-8 sequence (overlong or out of range)");
            }
            return p + 4;
        }
        dec.pos = p;
        throw dec.syntaxError("Invalid UTF-8 start byte");
    }

    static void skipString(Utf8JsonByteDecoder dec, int p) throws IOException {
        byte[] b = dec.buf;
        int e = dec.end;
        while (p < e) {
            byte c = b[p];
            if (c == '"') {
                dec.pos = p + 1;
                return;
            }
            if (c == '\\') {
                p++;
                if (p >= e) {
                    dec.pos = p;
                    throw dec.syntaxError("Unexpected end-of-input in string escape");
                }
                byte esc = b[p];
                switch (esc) {
                    case '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> p++;
                    case 'u' -> {
                        if (p + 4 >= e) {
                            dec.pos = p;
                            throw dec.syntaxError("Incomplete unicode escape in string");
                        }
                        for (int i = 1; i <= 4; i++) {
                            if (hexValue(b[p + i]) < 0) {
                                dec.pos = p + i;
                                throw dec.syntaxError("Invalid hex digit in unicode escape");
                            }
                        }
                        p += 5;
                    }
                    default -> {
                        dec.pos = p;
                        throw dec.syntaxError("Unrecognized character escape");
                    }
                }
            } else if (c < 0) {
                p = validateUtf8Sequence(dec, b, p, e);
            } else if (c < 0x20) {
                dec.pos = p;
                throw dec.syntaxError("Unescaped control character in string");
            } else {
                p++;
            }
        }
        dec.pos = e;
        throw dec.syntaxError("Unexpected end-of-input in string");
    }

    static String decodeStringSlow(Utf8JsonByteDecoder dec,
                                   int start,
                                   int firstSpecial,
                                   boolean finishVal,
                                   boolean isName) throws IOException {
        byte[] b = dec.buf;
        int e = dec.end;
        int maxLen = isName ? dec.maxNameLength : dec.maxStringLength;
        // Fast path: validated non-ASCII UTF-8 without any backslash escapes or control characters.
        if (b[firstSpecial] < 0) {
            int p = firstSpecial;
            boolean hasEscape = false;
            while (p < e) {
                byte c = b[p];
                if (c == '"') {
                    String decoded = new String(b, start, p - start, StandardCharsets.UTF_8);
                    if (decoded.length() > maxLen) {
                        if (isName) {
                            dec.streamReadConstraints.validateNameLength(decoded.length());
                        } else {
                            dec.streamReadConstraints.validateStringLength(decoded.length());
                        }
                    }
                    dec.pos = p + 1;
                    if (finishVal) {
                        dec.finishValue();
                    }
                    return decoded;
                }
                if (c == '\\') {
                    hasEscape = true;
                    break;
                }
                if (c < 0) {
                    p = validateUtf8Sequence(dec, b, p, e);
                } else if (c < 0x20) {
                    dec.pos = p;
                    throw dec.syntaxError("Unescaped control character in string");
                } else {
                    p++;
                }
            }
            if (!hasEscape) {
                dec.pos = e;
                throw dec.syntaxError("Unexpected end-of-input in String value");
            }
        }

        // Full escaped + strictly validated UTF-8 decoding into reusable char[] scratch buffer.
        char[] out = dec.scratchChars;
        if (out == null) {
            out = new char[128];
            dec.scratchChars = out;
        }
        int outLen = 0;
        int p = start;
        while (p < e) {
            byte c = b[p];
            if (c == '"') {
                dec.pos = p + 1;
                if (finishVal) {
                    dec.finishValue();
                }
                return new String(out, 0, outLen);
            }
            if (c == '\\') {
                p++;
                if (p >= e) {
                    dec.pos = p;
                    throw dec.syntaxError("Unexpected end-of-input in string escape");
                }
                byte esc = b[p++];
                char decoded;
                switch (esc) {
                    case '"' -> decoded = '"';
                    case '\\' -> decoded = '\\';
                    case '/' -> decoded = '/';
                    case 'b' -> decoded = '\b';
                    case 'f' -> decoded = '\f';
                    case 'n' -> decoded = '\n';
                    case 'r' -> decoded = '\r';
                    case 't' -> decoded = '\t';
                    case 'u' -> {
                        if (p + 4 > e) {
                            dec.pos = p;
                            throw dec.syntaxError("Incomplete unicode escape");
                        }
                        int h0 = hexValue(b[p]);
                        int h1 = hexValue(b[p + 1]);
                        int h2 = hexValue(b[p + 2]);
                        int h3 = hexValue(b[p + 3]);
                        if ((h0 | h1 | h2 | h3) < 0) {
                            dec.pos = p;
                            throw dec.syntaxError("Invalid hex digit in unicode escape");
                        }
                        decoded = (char) ((h0 << 12) | (h1 << 8) | (h2 << 4) | h3);
                        p += 4;
                    }
                    default -> {
                        dec.pos = p - 1;
                        throw dec.syntaxError("Unrecognized character escape");
                    }
                }
                if (outLen >= maxLen) {
                    validateLen(dec, outLen + 1, isName);
                }
                if (outLen >= out.length) {
                    out = Arrays.copyOf(out, out.length << 1);
                    dec.scratchChars = out;
                }
                out[outLen++] = decoded;
            } else if (c >= 0) {
                if (c < 0x20) {
                    dec.pos = p;
                    throw dec.syntaxError("Unescaped control character in string");
                }
                if (outLen >= maxLen) {
                    validateLen(dec, outLen + 1, isName);
                }
                if (outLen >= out.length) {
                    out = Arrays.copyOf(out, out.length << 1);
                    dec.scratchChars = out;
                }
                out[outLen++] = (char) c;
                p++;
            } else {
                int nextP = validateUtf8Sequence(dec, b, p, e);
                int seqLen = nextP - p;
                int b0 = c & 0xFF;
                if (seqLen == 2) {
                    int cp = ((b0 & 0x1F) << 6) | (b[p + 1] & 0x3F);
                    if (outLen >= maxLen) {
                        validateLen(dec, outLen + 1, isName);
                    }
                    if (outLen >= out.length) {
                        out = Arrays.copyOf(out, out.length << 1);
                        dec.scratchChars = out;
                    }
                    out[outLen++] = (char) cp;
                } else if (seqLen == 3) {
                    int cp = ((b0 & 0x0F) << 12) | ((b[p + 1] & 0x3F) << 6) | (b[p + 2] & 0x3F);
                    if (outLen >= maxLen) {
                        validateLen(dec, outLen + 1, isName);
                    }
                    if (outLen >= out.length) {
                        out = Arrays.copyOf(out, out.length << 1);
                        dec.scratchChars = out;
                    }
                    out[outLen++] = (char) cp;
                } else {
                    int cp = ((b0 & 0x07) << 18) | ((b[p + 1] & 0x3F) << 12)
                        | ((b[p + 2] & 0x3F) << 6) | (b[p + 3] & 0x3F);
                    cp -= 0x10000;
                    if (outLen + 2 > maxLen) {
                        validateLen(dec, outLen + 2, isName);
                    }
                    if (outLen + 2 > out.length) {
                        out = Arrays.copyOf(out, Math.max(out.length << 1, outLen + 2));
                        dec.scratchChars = out;
                    }
                    out[outLen++] = (char) (0xD800 + (cp >> 10));
                    out[outLen++] = (char) (0xDC00 + (cp & 0x3FF));
                }
                p = nextP;
            }
        }
        dec.pos = e;
        throw dec.syntaxError("Unexpected end-of-input in String value");
    }

    private static void validateLen(Utf8JsonByteDecoder dec, int len, boolean isName) {
        if (isName) {
            dec.streamReadConstraints.validateNameLength(len);
        } else {
            dec.streamReadConstraints.validateStringLength(len);
        }
    }

    private static int hexValue(byte b) {
        if (b >= '0' && b <= '9') {
            return b - '0';
        }
        if (b >= 'a' && b <= 'f') {
            return b - 'a' + 10;
        }
        if (b >= 'A' && b <= 'F') {
            return b - 'A' + 10;
        }
        return -1;
    }
}
