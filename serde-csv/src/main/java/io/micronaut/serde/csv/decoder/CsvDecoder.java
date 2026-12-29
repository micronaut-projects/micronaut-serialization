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
package io.micronaut.serde.csv.decoder;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.json.tree.JsonNode;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.LimitingStream;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.mapper.CsvRecordMappings;
import io.micronaut.serde.support.AbstractStreamDecoder;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Decodes CSV records from a logical row map into {@link Decoder} token events.
 */
@Internal
public abstract class CsvDecoder extends AbstractStreamDecoder implements CsvStreamDecoder {

    private final Map<String, @Nullable String> row;
    private final boolean nullOnEmpty;
    private final @Nullable CsvLineDecoder lineDecoder;
    private AbstractStreamDecoder.@Nullable TokenType token = AbstractStreamDecoder.TokenType.START_OBJECT;
    @Nullable
    private String currentKey;
    @Nullable
    private String currentValue;
    /**
     * The format of the record in the cell, if the reader of the cell can open it as an object.
     */
    private @Nullable CsvFormatConfig inlineFormat;
    private java.util.Iterator<java.util.Map.Entry<String, @Nullable String>> entryIterator;

    protected CsvDecoder(Map<String, @Nullable String> row,
                         boolean nullOnEmpty,
                         @Nullable CsvLineDecoder lineDecoder) {
        this(row, nullOnEmpty, lineDecoder, LimitingStream.DEFAULT_LIMITS);
    }

    protected CsvDecoder(Map<String, @Nullable String> row,
                         boolean nullOnEmpty,
                         @Nullable CsvLineDecoder lineDecoder,
                         LimitingStream.RemainingLimits limits) {
        super(limits);
        this.row = row;
        this.nullOnEmpty = nullOnEmpty;
        this.lineDecoder = lineDecoder;
        // Create iterator over entry set for ordered traversal
        this.entryIterator = row.entrySet().iterator();
    }

    /**
     * Returns the current limits for this decoder. Used by inline decoders to inherit
     * parent limits instead of using defaults.
     *
     * @return The current limits
     */
    protected LimitingStream.RemainingLimits getLimits() {
        return ourLimits();
    }

    /**
     * Returns the logical row backing this decoder.
     *
     * @return the logical row backing this decoder
     */
    public Map<String, @Nullable String> row() {
        return row;
    }

    @Override
    protected AbstractStreamDecoder.TokenType currentToken() {
        AbstractStreamDecoder.TokenType t = token;
        if (t == null) {
            throw new IllegalStateException("No current token");
        }
        return t;
    }

    @Override
    public void nextToken() {
        AbstractStreamDecoder.TokenType t = token;
        if (t == null) {
            return;
        }
        switch (t) {
            case START_OBJECT -> advanceToKeyOrEnd();
            case KEY -> token = currentValue == null && nullOnEmpty
                ? TokenType.NULL
                : TokenType.STRING;
            case STRING, NULL -> advanceToKeyOrEnd();
            case END_OBJECT -> token = null;
            default -> {
                // no-op
            }
        }
    }

    private void advanceToKeyOrEnd() {
        if (entryIterator.hasNext()) {
            Map.Entry<String, @Nullable String> entry = entryIterator.next();
            currentKey = entry.getKey();
            currentValue = entry.getValue();
            token = AbstractStreamDecoder.TokenType.KEY;
        } else {
            currentKey = null;
            currentValue = null;
            token = AbstractStreamDecoder.TokenType.END_OBJECT;
        }
    }

    /**
     * Returns whether this decoder is positioned on a scalar cell that carries an inline CSV
     * record, rather than at the start of a row object.
     *
     * @return {@code true} when the current token is a scalar value
     */
    public boolean isInlineValue() {
        AbstractStreamDecoder.TokenType t = token;
        return t != null && t != AbstractStreamDecoder.TokenType.START_OBJECT;
    }

    /**
     * Decodes the current cell as a self-contained inline CSV record using the given format and
     * returns a decoder over the resulting property row. A nested bean is encoded into a single
     * cell, so the deserializer that knows the target type asks for the inline record instead of
     * calling {@link #decodeObject(Argument)}.
     *
     * @param format The format of the inline value
     * @return A decoder positioned at the start of the inline record
     * @throws IOException If the cell cannot be decoded
     */
    public CsvDecoder decodeInlineObject(CsvFormatConfig format) throws IOException {
        return decodeInlineRecord(format, false);
    }

    private CsvDecoder decodeInlineRecord(CsvFormatConfig format, boolean keyedByColumn) throws IOException {
        CsvLineDecoder decoder = lineDecoder;
        if (decoder == null) {
            throw createDeserializationException(
                "Cannot decode the inline CSV value: no CSV line decoder is configured.", currentValue);
        }
        List<@Nullable String> cells = decoder.decodeLine(format, currentValue == null ? "" : currentValue);
        Map<String, @Nullable String> propertyValues = keyedByColumn
            ? CsvRecordMappings.rowToColumnMap(format, cells)
            : CsvRecordMappings.rowToPropertyMap(format, cells);
        // The value decoder is independent of this row; move past the cell before returning it.
        nextToken();
        // Inherit limits from this decoder to respect mapper-configured limits
        return forRow(propertyValues, format.nullOnEmpty(), decoder, getLimits());
    }

    /**
     * Creates a decoder positioned at a single cell of this row, which inherits the remaining
     * limits of this decoder.
     *
     * @param key         The property name
     * @param value       The cell value
     * @param nullOnEmpty Whether missing values are decoded as null
     * @param codec       The codec used to decode a nested record from the cell
     * @return The decoder positioned at the value
     * @since 3.3.0
     */
    public CsvDecoder decodeCell(String key, String value, boolean nullOnEmpty, @Nullable CsvLineDecoder codec) {
        CsvDecoder cell = forRow(Map.of(key, value), nullOnEmpty, codec, getLimits());
        cell.nextToken(); // START_OBJECT -> KEY
        cell.nextToken(); // KEY -> STRING
        return cell;
    }

    /**
     * Creates a decoder like {@link #decodeCell(String, String, boolean, CsvLineDecoder)} for a
     * deserializer that can read the cell as text or as an object.
     *
     * @param key          The property name
     * @param value        The cell value
     * @param nullOnEmpty  Whether missing values are decoded as null
     * @param codec        The codec used to decode a nested record from the cell
     * @param inlineFormat The format of the record in the cell, or {@code null} if it has none
     * @return The decoder positioned at the value
     * @since 3.3.0
     */
    public CsvDecoder decodeCell(String key,
                                 String value,
                                 boolean nullOnEmpty,
                                 @Nullable CsvLineDecoder codec,
                                 @Nullable CsvFormatConfig inlineFormat) {
        CsvDecoder cell = decodeCell(key, value, nullOnEmpty, codec);
        cell.inlineFormat = inlineFormat;
        return cell;
    }

    @Override
    protected AbstractStreamDecoder decodeObject0(TokenType currentToken) throws IOException {
        CsvFormatConfig format = inlineFormat;
        if (format == null || currentToken != TokenType.STRING) {
            return super.decodeObject0(currentToken);
        }
        if (format.columns().isEmpty()) {
            throw createDeserializationException("Cannot decode the value of '" + currentKey
                + "' as an object: set the columns of its @CsvFormat.", currentValue);
        }
        // A selected serde reads and writes the column names of the format
        CsvDecoder record = decodeInlineRecord(format, true);
        return record.decodeObject0(record.currentToken());
    }

    @Override
    protected String getCurrentKey() {
        return Objects.requireNonNull(currentKey, "Not at a field name");
    }

    @Override
    protected String getString() {
        return currentValue == null ? "" : currentValue;
    }

    @Override
    protected boolean getBoolean() {
        return Boolean.parseBoolean(currentValue);
    }

    @Override
    protected long getLong() {
        return Long.parseLong(currentValue == null ? "" : currentValue);
    }

    @Override
    protected double getDouble() {
        return Double.parseDouble(currentValue == null ? "" : currentValue);
    }

    @Override
    protected BigInteger getBigInteger() {
        return new BigInteger(currentValue == null ? "" : currentValue);
    }

    @Override
    protected BigDecimal getBigDecimal() {
        return new BigDecimal(currentValue == null ? "" : currentValue);
    }

    @Override
    protected Number getBestNumber() {
        String v = currentValue == null ? "" : currentValue;
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException ignored) {
            // not an int; try the wider types below
        }
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException ignored) {
            // not a long; try the floating point types below
        }
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException ignored) {
            // not a double; fall back to a decimal
        }
        return new BigDecimal(v);
    }

    @Override
    protected String coerceScalarToString(AbstractStreamDecoder.TokenType currentToken) {
        return currentValue == null ? "" : currentValue;
    }

    @Override
    protected void skipChildren() {
        // no-op: CSV cells are flat strings
    }

    @Override
    public JsonNode decodeNode() throws IOException {
        throw createDeserializationException("decodeNode() not supported in CSV decoder.", currentValue);
    }

    @Override
    public Decoder decodeBuffer() {
        return this;
    }

    public static CsvDecoder forRow(Map<String, @Nullable String> row) {
        return forRow(row, true, null, LimitingStream.DEFAULT_LIMITS);
    }

    public static CsvDecoder forRow(Map<String, @Nullable String> row,
                                    boolean nullOnEmpty,
                                    @Nullable CsvLineDecoder lineDecoder) {
        return forRow(row, nullOnEmpty, lineDecoder, LimitingStream.DEFAULT_LIMITS);
    }

    public static CsvDecoder forRow(Map<String, @Nullable String> row,
                                    boolean nullOnEmpty,
                                    @Nullable CsvLineDecoder lineDecoder,
                                    LimitingStream.RemainingLimits limits) {
        return new CsvDecoder(row, nullOnEmpty, lineDecoder, limits) {
            @Override
            public void close() {
                // no-op
            }

            @Override
            public IOException createDeserializationException(String message, @Nullable Object invalidValue) {
                return new IOException(message);
            }
        };
    }

    @Override
    public boolean hasNextRow() {
        return false;
    }

    @Override
    public boolean hasNextRow(Argument<?> type) {
        return hasNextRow();
    }
}
