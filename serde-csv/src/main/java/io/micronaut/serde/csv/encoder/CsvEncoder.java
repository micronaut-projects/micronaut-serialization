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
package io.micronaut.serde.csv.encoder;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareEncoder;
import io.micronaut.serde.KeysSupport;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.csv.CsvUnknownColumnPolicy;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.error.CsvException;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import io.micronaut.serde.csv.keys.CsvKeysProvider;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Encodes logical cell values using the backend CSV library.
 *
 * <p>A CSV record is a flat sequence of cells. When a value is itself a bean, its properties are
 * gathered into a temporary cell buffer and rendered as one delimited value by the configured
 * {@link CsvLineEncoder}. Whether a value is a whole record or one cell is decided solely by the
 * annotations on the {@link Argument} the serializer is given: an argument annotated with
 * {@link CsvFormat} is encoded as a single value, everything else is encoded as a record.</p>
 */
@Internal
@SuppressWarnings("checkstyle:DesignForExtension")
public abstract class CsvEncoder implements Encoder, KeysAwareEncoder {

    private static final int CSV_KEYS_INDEX = KeysSupport.indexOf(new CsvKeysProvider());

    protected String currentKey = "";
    private @Nullable CsvLineEncoder lineEncoder;
    private char delimiter = CsvFormatConfig.DEFAULT.delimiter();
    private String lineSeparator = CsvFormatConfig.DEFAULT.lineSeparator();
    private char quoteChar = CsvFormatConfig.DEFAULT.quote();
    private char escapeChar = CsvFormatConfig.DEFAULT.escape();
    private String nullValue = CsvFormatConfig.DEFAULT.nullValue();
    private final List<@Nullable Object> bufferA = new ArrayList<>();
    private final List<@Nullable Object> bufferB = new ArrayList<>();
    private List<@Nullable Object> columnValues = bufferA;
    private boolean usingBufferA = true;
    private final Deque<ValueFrame> valueFrames = new ArrayDeque<>();
    private final Map<InlineType, CsvColumnLayout> inlineLayouts = new HashMap<>();
    private boolean recordOpen;
    private List<?> lastRow = List.of();
    private boolean lastRowDirty = false;
    @Nullable
    private CsvColumnLayout columnLayout;
    private @Nullable List<@Nullable Object> projectedRow;
    @Nullable
    private Class<?> currentRowSubtype;

    protected CsvEncoder() {
        this(null);
    }

    /**
     * @param lineEncoder The codec used to render a bean value into a single cell
     */
    protected CsvEncoder(@Nullable CsvLineEncoder lineEncoder) {
        this.lineEncoder = lineEncoder;
    }

    /**
     * Sets the codec used to render a bean value into a single cell. The backend mapper installs
     * it before serialization so that the encoder can render a bean value without the enclosing
     * bean serializer knowing anything about CSV cells.
     *
     * @param lineEncoder The line encoder
     */
    public void setLineEncoder(@Nullable CsvLineEncoder lineEncoder) {
        this.lineEncoder = lineEncoder;
    }

    /**
     * Applies a resolved CSV format to this encoder. Backends consume the individual
     * properties when they create their native printer.
     *
     * @param config The resolved format
     */
    public void configure(CsvFormatConfig config) {
        setDelimiter(config.delimiter());
        setLineSeparator(config.lineSeparator());
        setQuoteChar(config.quote());
        setEscapeChar(config.escape());
        setNullValue(config.nullValue());
    }

    /**
     * Configures the column layout for header-driven projection. When set, each row's cells
     * are placed by key into a fixed-size array aligned with the header columns; missing
     * columns become null and unknown keys follow the layout's policy.
     *
     * @param layout The column layout, or {@code null} to disable projection (legacy append mode)
     */
    public void configureColumns(@Nullable CsvColumnLayout layout) {
        this.columnLayout = layout;
        if (layout != null) {
            projectedRow = new ArrayList<>(layout.size());
            for (int i = 0; i < layout.size(); i++) {
                projectedRow.add(null);
            }
        } else {
            projectedRow = null;
        }
    }

    /**
     * Returns the projected row values when projection is active, otherwise the cell values in
     * serializer order. Backends should use this in {@link #flushRow()} to iterate the
     * header-aligned cells.
     *
     * @return The row cells in header order (projected) or in serializer order (legacy)
     */
    public List<@Nullable Object> projectedValues() {
        if (projectedRow != null && valueFrames.isEmpty()) {
            return projectedRow;
        }
        return columnValues;
    }

    /**
     * Records the runtime subtype of the row currently being encoded so the STRICT
     * unknown-column error can name it. Called by the mapper before each row.
     *
     * @param subtype The runtime subtype class
     */
    public void setCurrentRowSubtype(@Nullable Class<?> subtype) {
        this.currentRowSubtype = subtype;
    }

    public void setDelimiter(char delimiter) {
        this.delimiter = delimiter;
    }

    public char delimiter() {
        return delimiter;
    }

    public void setLineSeparator(String lineSeparator) {
        this.lineSeparator = lineSeparator.isEmpty()
            ? CsvFormatConfig.DEFAULT.lineSeparator() : lineSeparator;
    }

    public String lineSeparator() {
        return lineSeparator;
    }

    public void setQuoteChar(char quoteChar) {
        this.quoteChar = quoteChar;
    }

    public char quoteChar() {
        return quoteChar;
    }

    public void setEscapeChar(char escapeChar) {
        this.escapeChar = escapeChar;
    }

    public char escapeChar() {
        return escapeChar;
    }

    public void setNullValue(String nullValue) {
        this.nullValue = nullValue;
    }

    public String nullValue() {
        return nullValue;
    }

    /**
     * Writes a header row before any data rows. Backends implement this to emit the
     * header using their own CSV printer/parser.
     *
     * @param header The header columns
     * @throws IOException If the header cannot be written
     */
    public abstract void writeHeader(List<String> header) throws IOException;

    /**
     * Returns the logical cell values of the last flushed row. Nulls are preserved; the backend
     * is responsible for rendering them using the configured null value.
     *
     * <p>The underlying cell objects are only materialized as {@link String} values when this
     * method is actually called, so no per-row copy is made while flushing rows.
     *
     * @return The last row's cell values
     */
    public List<@Nullable String> lastRow() {
        if (lastRowDirty) {
            List<@Nullable String> materialized = new ArrayList<>(lastRow.size());
            for (Object value : lastRow) {
                materialized.add(value == null ? null : String.valueOf(value));
            }
            lastRow = Collections.unmodifiableList(materialized);
            lastRowDirty = false;
        }
        @SuppressWarnings("unchecked")
        List<@Nullable String> result = (List<@Nullable String>) lastRow;
        return result;
    }

    /**
     * Starts an object. The first object of a row is the row itself; an object whose argument is
     * annotated with {@link CsvFormat} is a single value and its properties are gathered into one
     * cell. An object that is neither starts a new row only when no row is open, otherwise it
     * cannot be represented in a flat CSV record and is rejected.
     *
     * @param type The object type, including any format annotation carried by the property
     * @return This encoder
     * @throws IOException If the object cannot be started
     */
    @Override
    public Encoder encodeObject(Argument<?> type) throws IOException {
        if (!recordOpen) {
            recordOpen = true;
            if (projectedRow != null) {
                Collections.fill(projectedRow, null);
            }
            return this;
        }
        if (!type.getAnnotationMetadata().hasAnnotation(CsvFormat.class)) {
            throw new CsvException("Cannot encode the value of '" + currentKey + "' ("
                + type.getType().getName() + ") as a CSV cell: annotate the property with "
                + "@CsvFormat to encode it as a single delimited value.");
        }
        CsvFormatConfig format = CsvIntrospection.formatFor(type);
        CsvColumnLayout layout = inlineLayout(type, format);
        valueFrames.push(new ValueFrame(columnValues, format, currentKey, layout));
        columnValues = layout == null ? new ArrayList<>() : new ArrayList<>(Collections.nCopies(layout.size(), null));
        return this;
    }

    /**
     * Returns the layout of an inline value. It is reused for all values of the same type and
     * format in the document.
     */
    private @Nullable CsvColumnLayout inlineLayout(Argument<?> type, CsvFormatConfig format) throws CsvException {
        boolean noColumns = format.columns().isEmpty();
        if (noColumns && !format.explicitColumns() && !Map.class.isAssignableFrom(type.getType())) {
            return null;
        }
        boolean custom = type.getAnnotationMetadata()
            .classValue(SerdeConfig.class, SerdeConfig.SERIALIZER_CLASS).isPresent();
        if (noColumns && !custom && Map.class.isAssignableFrom(type.getType())) {
            // The cell has only the values, so the keys could not be restored when reading
            throw new CsvException("Cannot encode the map '" + currentKey + "' as a CSV cell: "
                + "set the columns of its @CsvFormat to the keys of the map.");
        }
        if (noColumns && !format.explicitColumns()) {
            return null;
        }
        InlineType inlineType = new InlineType(type.getType(), format, custom);
        CsvColumnLayout cached = inlineLayouts.get(inlineType);
        if (cached != null) {
            return cached;
        }
        // The columns can differ from the order of the serializer, which can also omit values.
        // Configured columns are a selection that drops the other values of a bean. A serde that is
        // selected by the property reads the cells by column name, so it has to write exactly those.
        CsvColumnLayout layout = custom
            ? CsvColumnLayout.of(format.columns(), format.columns(), CsvUnknownColumnPolicy.STRICT)
            : CsvColumnLayout.of(
                format.columns(), format.propertyNames(), CsvIntrospection.formatFor(type.getType()),
                format.explicitColumns() ? CsvUnknownColumnPolicy.IGNORE : CsvUnknownColumnPolicy.STRICT);
        inlineLayouts.put(inlineType, layout);
        return layout;
    }

    @Override
    public void finishStructure() throws IOException {
        if (!valueFrames.isEmpty()) {
            ValueFrame frame = valueFrames.pop();
            CsvLineEncoder encoder = lineEncoder;
            if (encoder == null) {
                throw new CsvException("Cannot encode the CSV value of '" + frame.key
                    + "': no CSV line encoder is configured.");
            }
            String value = encoder.encodeLine(frame.format, materialize(columnValues));
            columnValues = frame.outer;
            addColumn(frame.key, value);
            return;
        }
        if (!recordOpen) {
            return;
        }
        recordOpen = false;
        flushRow();
        // Hand the current cell buffer over to lastRow() and swap to the other reusable buffer
        // for the next row. The per-row unmodifiable copy is only made when lastRow() is actually
        // called, not on every row. lastRow is overwritten each row so the buffer it previously
        // referenced is free to be reused.
        lastRow = columnValues;
        usingBufferA = !usingBufferA;
        columnValues = usingBufferA ? bufferA : bufferB;
        columnValues.clear();
        lastRowDirty = true;
    }

    @Override
    public void encodeKey(String key) throws IOException {
        currentKey = key;
    }

    @Override
    public void encodeKey(Keys keys, int index) throws IOException {
        String key = (String) KeysSupport.get(keys, CSV_KEYS_INDEX)[index];
        encodeKey(key);
    }

    @Override
    public void encodeString(String value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeBoolean(boolean value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeByte(byte value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeShort(short value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeChar(char value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeInt(int value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeLong(long value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeFloat(float value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeDouble(double value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeBigInteger(BigInteger value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeBigDecimal(BigDecimal value) throws IOException {
        addColumn(currentKey, value);
    }

    @Override
    public void encodeNull() throws IOException {
        addColumn(currentKey, null);
    }

    @Override
    public Encoder encodeArray(Argument<?> type) {
        throw new UnsupportedOperationException("Arrays are not supported as CSV cell values");
    }

    protected abstract void flushRow() throws IOException;

    /**
     * Adds a column value. When a column layout is configured, the value is placed at the
     * header index; otherwise it is appended to the cell buffer (legacy mode).
     *
     * @param key The column name or property name
     * @param value The cell value
     * @throws IOException If no record is open, or if the unknown column policy is STRICT and an
     *                     unknown key is encountered
     */
    public void addColumn(String key, @Nullable Object value) throws IOException {
        if (!recordOpen) {
            // The cell would never be written
            throw new CsvException("Cannot write a scalar value as a CSV record. Use a bean or a map.");
        }
        CsvColumnLayout layout = columnLayout;
        ValueFrame frame = valueFrames.peek();
        if (frame != null && frame.layout != null) {
            addInlineColumn(frame, frame.layout, key, value);
        } else if (layout != null && frame == null) {
            addRowColumn(layout, key, value);
        } else {
            columnValues.add(value);
        }
    }

    private void addInlineColumn(ValueFrame frame, CsvColumnLayout layout, String key, @Nullable Object value) throws CsvException {
        Integer idx = layout.indexOf(key);
        if (idx != null) {
            columnValues.set(idx, value);
        } else if (layout.unknownColumnPolicy() == CsvUnknownColumnPolicy.STRICT) {
            throw new CsvException("Unknown column '" + key + "' in the value of '" + frame.key + "'");
        }
    }

    private void addRowColumn(CsvColumnLayout layout, String key, @Nullable Object value) throws CsvException {
        Integer idx = layout.indexOf(key);
        if (idx != null) {
            if (projectedRow != null && idx < projectedRow.size()) {
                projectedRow.set(idx, value);
            }
        } else if (layout.unknownColumnPolicy() == CsvUnknownColumnPolicy.STRICT) {
            String subtypeInfo = currentRowSubtype != null ? " (subtype: " + currentRowSubtype.getName() + ")" : "";
            throw new CsvException("Unknown column '" + key + "' not in header" + subtypeInfo);
        }
    }

    private static List<@Nullable String> materialize(List<@Nullable Object> cells) {
        List<@Nullable String> values = new ArrayList<>(cells.size());
        for (Object cell : cells) {
            values.add(cell == null ? null : String.valueOf(cell));
        }
        return values;
    }

    /**
     * Identifies the layout of inline values.
     *
     * @param type   The type of the values
     * @param format The format of the values
     * @param custom Whether the property selects the serializer
     */
    private record InlineType(Class<?> type, CsvFormatConfig format, boolean custom) {
    }

    /**
     * One bean value that is being gathered into a single cell. It only holds the data needed to
     * render the cell and append it to the surrounding collection of cell values.
     *
     * @param outer  The cell collection to append the rendered value to
     * @param format The format used to render the value
     * @param key    The property key of the value
     * @param layout The configured columns of the value, or {@code null} to append the cells
     */
    private record ValueFrame(List<@Nullable Object> outer, CsvFormatConfig format, String key, @Nullable CsvColumnLayout layout) {
    }
}
