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

import java.math.BigInteger;

/**
 * Exact IEEE-754 {@code double} parsing helpers using short exact powers of ten and a 128-bit
 * Eisel-Lemire fast path for up to 19 significant digits.
 */
@Internal
final class Utf8JsonDoubleParser {

    // Exact IEEE-754 powers of ten (10^0 .. 10^22 are exact doubles).
    static final double[] EXACT_POW10 = {
        1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10,
        1e11, 1e12, 1e13, 1e14, 1e15, 1e16, 1e17, 1e18, 1e19, 1e20, 1e21, 1e22
    };

    static final int MIN_POW5_EXP = -30;
    static final int MAX_POW5_EXP = 30;
    private static final long[] POW5_HI = new long[MAX_POW5_EXP - MIN_POW5_EXP + 1];
    private static final long[] POW5_LO = new long[MAX_POW5_EXP - MIN_POW5_EXP + 1];
    private static final int[] POW5_BIN_EXP = new int[MAX_POW5_EXP - MIN_POW5_EXP + 1];

    static {
        BigInteger five = BigInteger.valueOf(5);
        for (int q = MIN_POW5_EXP; q <= MAX_POW5_EXP; q++) {
            int idx = q - MIN_POW5_EXP;
            if (q >= 0) {
                BigInteger num = five.pow(q);
                int bitLen = num.bitLength();
                BigInteger scaled = num.shiftLeft(128 - bitLen);
                POW5_HI[idx] = scaled.shiftRight(64).longValue();
                POW5_LO[idx] = scaled.longValue();
                POW5_BIN_EXP[idx] = bitLen - 1;
            } else {
                BigInteger den = five.pow(-q);
                int k = 127 + den.bitLength();
                BigInteger scaled = BigInteger.ONE.shiftLeft(k).divide(den);
                while (scaled.bitLength() > 128) {
                    k--;
                    scaled = BigInteger.ONE.shiftLeft(k).divide(den);
                }
                while (scaled.bitLength() < 128) {
                    k++;
                    scaled = BigInteger.ONE.shiftLeft(k).divide(den);
                }
                POW5_HI[idx] = scaled.shiftRight(64).longValue();
                POW5_LO[idx] = scaled.longValue();
                POW5_BIN_EXP[idx] = 127 - k;
            }
        }
    }

    private Utf8JsonDoubleParser() {
    }

    /**
     * Attempts to compute the exact IEEE-754 {@code double} for {@code (-1)^negative * mantissa * 10^exp10}.
     *
     * @return The exact double value, or {@link Double#NaN} if the caller should fall back to {@link Double#parseDouble}
     */
    static double tryEiselLemire(long mantissa, int exp10, boolean negative) {
        if (mantissa == 0L) {
            return negative ? -0.0 : 0.0;
        }
        int lz = Long.numberOfLeadingZeros(mantissa);
        long sig = mantissa << lz;
        int idx = exp10 - MIN_POW5_EXP;
        long pow5Hi = POW5_HI[idx];
        long pow5Lo = POW5_LO[idx];

        long upper = unsignedMultiplyHigh(sig, pow5Hi);
        long lower = sig * pow5Hi;
        long mid = unsignedMultiplyHigh(sig, pow5Lo);
        lower += mid;
        if (Long.compareUnsigned(lower, mid) < 0) {
            upper++;
        }
        // If lower is within 2 ULPs of overflowing into upper, fall back to exact Double.parseDouble.
        if (Long.compareUnsigned(lower, -2L) >= 0) {
            return Double.NaN;
        }
        int upperBit = (int) (upper >>> 63);
        int shift = upperBit + 9;
        long mant = upper >>> shift;
        long rem = upper & ((1L << shift) - 1L);
        if (rem == 0L && (mant & 1L) == 1L) {
            // Exact halfway tie: fall back to Double.parseDouble.
            return Double.NaN;
        }
        mant = (mant + 1L) >>> 1;
        int exp2 = 63 + upperBit + exp10 - lz + POW5_BIN_EXP[idx];
        if (mant == (1L << 53)) {
            mant >>>= 1;
            exp2++;
        }
        int biasedExp = exp2 + 1023;
        if (biasedExp <= 0 || biasedExp >= 2047) {
            return Double.NaN;
        }
        long bits = (negative ? Long.MIN_VALUE : 0L) | ((long) biasedExp << 52) | (mant & 0x000F_FFFF_FFFF_FFFFL);
        return Double.longBitsToDouble(bits);
    }

    private static long unsignedMultiplyHigh(long x, long y) {
        return Math.multiplyHigh(x, y) + ((x >> 63) & y) + ((y >> 63) & x);
    }
}
