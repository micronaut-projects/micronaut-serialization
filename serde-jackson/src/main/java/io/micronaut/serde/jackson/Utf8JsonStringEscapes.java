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
 * Cold-path UTF-8 and JSON escape string decoding and skipping helpers for {@link Utf8JsonByteDecoder}.
 */
@Internal
final class Utf8JsonStringEscapes {

    private Utf8JsonStringEscapes() {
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
                    throw dec.syntaxError("Unexpected end-of-input in string escape");
                }
                byte esc = b[p];
                switch (esc) {
                    case '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> p++;
                    case 'u' -> {
                        if (p + 4 >= e) {
                            throw dec.syntaxError("Incomplete unicode escape in string");
                        }
                        for (int i = 1; i <= 4; i++) {
                            if (hexValue(b[p + i]) < 0) {
                                throw dec.syntaxError("Invalid hex digit in unicode escape");
                            }
                        }
                        p += 5;
                    }
                    default -> throw dec.syntaxError("Unrecognized character escape");
                }
            } else if (c >= 0 && c < 0x20) {
                throw dec.syntaxError("Unescaped control character in string");
            } else {
                p++;
            }
        }
        throw dec.syntaxError("Unexpected end-of-input in string");
    }

    static String decodeStringSlow(Utf8JsonByteDecoder dec, int start, int firstSpecial, boolean finishVal) throws IOException {
        byte[] b = dec.buf;
        int e = dec.end;
        // Fast path: non-ASCII UTF-8 without any backslash escapes or control characters.
        if (b[firstSpecial] < 0) {
            int p = firstSpecial;
            boolean hasEscape = false;
            while (p < e) {
                byte c = b[p];
                if (c == '"') {
                    dec.pos = p + 1;
                    if (finishVal) {
                        dec.finishValue();
                    }
                    return new String(b, start, p - start, StandardCharsets.UTF_8);
                }
                if (c == '\\') {
                    hasEscape = true;
                    break;
                }
                if (c >= 0 && c < 0x20) {
                    throw dec.syntaxError("Unescaped control character in string");
                }
                p++;
            }
            if (!hasEscape) {
                throw dec.syntaxError("Unexpected end-of-input in String value");
            }
        }

        // Full escaped + UTF-8 decoding into reusable char[] scratch buffer.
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
                            throw dec.syntaxError("Incomplete unicode escape");
                        }
                        int h0 = hexValue(b[p]);
                        int h1 = hexValue(b[p + 1]);
                        int h2 = hexValue(b[p + 2]);
                        int h3 = hexValue(b[p + 3]);
                        if ((h0 | h1 | h2 | h3) < 0) {
                            throw dec.syntaxError("Invalid hex digit in unicode escape");
                        }
                        decoded = (char) ((h0 << 12) | (h1 << 8) | (h2 << 4) | h3);
                        p += 4;
                    }
                    default -> throw dec.syntaxError("Unrecognized character escape");
                }
                if (outLen >= out.length) {
                    out = Arrays.copyOf(out, out.length << 1);
                    dec.scratchChars = out;
                }
                out[outLen++] = decoded;
            } else if (c >= 0) {
                if (c < 0x20) {
                    throw dec.syntaxError("Unescaped control character in string");
                }
                if (outLen >= out.length) {
                    out = Arrays.copyOf(out, out.length << 1);
                    dec.scratchChars = out;
                }
                out[outLen++] = (char) c;
                p++;
            } else {
                int b0 = c & 0xFF;
                if ((b0 & 0xE0) == 0xC0) {
                    if (p + 1 >= e) {
                        throw dec.syntaxError("Truncated 2-byte UTF-8 sequence");
                    }
                    int b1 = b[p + 1] & 0xFF;
                    if ((b1 & 0xC0) != 0x80) {
                        throw dec.syntaxError("Invalid UTF-8 continuation byte");
                    }
                    int cp = ((b0 & 0x1F) << 6) | (b1 & 0x3F);
                    if (outLen >= out.length) {
                        out = Arrays.copyOf(out, out.length << 1);
                        dec.scratchChars = out;
                    }
                    out[outLen++] = (char) cp;
                    p += 2;
                } else if ((b0 & 0xF0) == 0xE0) {
                    if (p + 2 >= e) {
                        throw dec.syntaxError("Truncated 3-byte UTF-8 sequence");
                    }
                    int b1 = b[p + 1] & 0xFF;
                    int b2 = b[p + 2] & 0xFF;
                    if ((b1 & 0xC0) != 0x80 || (b2 & 0xC0) != 0x80) {
                        throw dec.syntaxError("Invalid UTF-8 continuation byte");
                    }
                    int cp = ((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                    if (outLen >= out.length) {
                        out = Arrays.copyOf(out, out.length << 1);
                        dec.scratchChars = out;
                    }
                    out[outLen++] = (char) cp;
                    p += 3;
                } else if ((b0 & 0xF8) == 0xF0) {
                    if (p + 3 >= e) {
                        throw dec.syntaxError("Truncated 4-byte UTF-8 sequence");
                    }
                    int b1 = b[p + 1] & 0xFF;
                    int b2 = b[p + 2] & 0xFF;
                    int b3 = b[p + 3] & 0xFF;
                    if ((b1 & 0xC0) != 0x80 || (b2 & 0xC0) != 0x80 || (b3 & 0xC0) != 0x80) {
                        throw dec.syntaxError("Invalid UTF-8 continuation byte");
                    }
                    int cp = ((b0 & 0x07) << 18) | ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F);
                    if (cp > 0x10FFFF) {
                        throw dec.syntaxError("Invalid UTF-8 code point");
                    }
                    cp -= 0x10000;
                    if (outLen + 2 > out.length) {
                        out = Arrays.copyOf(out, Math.max(out.length << 1, outLen + 2));
                        dec.scratchChars = out;
                    }
                    out[outLen++] = (char) (0xD800 + (cp >> 10));
                    out[outLen++] = (char) (0xDC00 + (cp & 0x3FF));
                    p += 4;
                } else {
                    throw dec.syntaxError("Invalid UTF-8 start byte");
                }
            }
        }
        throw dec.syntaxError("Unexpected end-of-input in String value");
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
