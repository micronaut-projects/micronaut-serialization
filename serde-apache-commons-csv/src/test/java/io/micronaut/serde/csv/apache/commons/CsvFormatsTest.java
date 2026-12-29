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
package io.micronaut.serde.csv.apache.commons;

import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CsvFormatsTest {

    @Test
    void testDefaultFormatHasExpectedSettings() {
        var format = CsvFormats.DEFAULT;
        assertEquals("", format.getNullString());
        assertEquals(null, format.getCommentMarker());
    }

    @Test
    void equalConfigsShareOneParserFormat() {
        CsvFormatConfig first = CsvFormatConfig.DEFAULT.withColumns(true, List.of("x", "y"), List.of("x", "y"));
        CsvFormatConfig second = CsvFormatConfig.DEFAULT.withColumns(true, List.of("x", "y"), List.of("x", "y"));

        assertNotSame(first, second);
        assertSame(CsvFormats.parseLineFormat(first), CsvFormats.parseLineFormat(second));
        assertSame(CsvFormats.format(first, true), CsvFormats.format(second, true));
    }
}
