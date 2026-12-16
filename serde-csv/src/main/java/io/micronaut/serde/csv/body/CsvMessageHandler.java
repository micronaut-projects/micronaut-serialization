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
package io.micronaut.serde.csv.body;

import io.micronaut.context.annotation.BootstrapContextCompatible;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Order;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.type.Argument;
import io.micronaut.core.type.Headers;
import io.micronaut.core.type.MutableHeaders;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Consumes;
import io.micronaut.http.annotation.Produces;
import io.micronaut.http.body.ByteBodyFactory;
import io.micronaut.http.body.CloseableByteBody;
import io.micronaut.http.body.MessageBodyHandler;
import io.micronaut.http.body.ResponseBodyWriter;
import io.micronaut.http.codec.CodecException;
import io.micronaut.serde.csv.CsvHeader;
import io.micronaut.serde.csv.CsvObjectMapper;
import io.micronaut.serde.csv.annotation.CsvFormat;
import io.micronaut.serde.csv.introspection.CsvFormatConfig;
import io.micronaut.serde.csv.introspection.CsvIntrospection;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.annotation.Documented;
import java.nio.charset.Charset;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.*;

/**
 * {@link MessageBodyHandler} that encodes and decodes CSV using the {@link CsvObjectMapper}.
 *
 * @param <T> The handled type
 * @since 3.2.5
 */
@Order(CsvMessageHandler.ORDER)
@Singleton
@CsvMessageHandler.ProducesCsv
@CsvMessageHandler.ConsumesCsv
@BootstrapContextCompatible
public final class CsvMessageHandler<T> implements MessageBodyHandler<T>, ResponseBodyWriter<T> {

    /**
     * Prefer JSON handlers for generic negotiation; CSV is selected by media type.
     */
    public static final int ORDER = 10;

    private final CsvObjectMapper csvObjectMapper;

    /**
     * Creates the CSV message body handler.
     *
     * @param csvObjectMapper The CSV object mapper used to read and write values
     */
    public CsvMessageHandler(CsvObjectMapper csvObjectMapper) {
        this.csvObjectMapper = csvObjectMapper;
    }

    @Override
    public boolean isReadable(Argument<T> type, @Nullable MediaType mediaType) {
        return isCsv(mediaType) && isReadableType(type.getType());
    }

    @Override
    public boolean isWriteable(Argument<T> type, @Nullable MediaType mediaType) {
        return isCsv(mediaType);
    }

    private static boolean isCsv(@Nullable MediaType mediaType) {
        return mediaType != null
            && "text".equals(mediaType.getType())
            && "csv".equals(mediaType.getSubtype());
    }

    private static boolean isReadableType(Class<?> rawType) {
        // Genuine collections take the CSV list path. A serializable bean POJO that incidentally
        // implements Iterable (e.g. a wrapper delegating to a collection field) is still a single
        // bean: one CSV row whose columns are its properties, just like Jackson Databind treats
        // an Iterable-implementing POJO as a bean rather than a collection.
        return isSupportedCollection(rawType) || isBeanType(rawType);
    }

    /**
     * Returns true when the type has compile-time bean metadata (@Serdeable/@Introspected) and can
     * therefore be mapped as a single CSV bean row. This takes precedence over Iterable detection so
     * that bean POJOs implementing Iterable are not misrouted as lists.
     */
    private static boolean isBeanType(Class<?> rawType) {
        return BeanIntrospector.SHARED.findIntrospection(rawType).isPresent();
    }

    @Override
    public T read(Argument<T> type, @Nullable MediaType mediaType, @Nullable Headers httpHeaders, InputStream inputStream) {
        Class<?> rawType = type.getType();
        boolean iterable = Iterable.class.isAssignableFrom(rawType);
        Charset charset = charset(mediaType);
        try {
            // A bean POJO implementing Iterable is read as a single bean row, not as a list of elements.
            if (isBeanType(rawType)) {
                T first = csvObjectMapper.readValue(inputStream, charset, type);
                if (first == null) {
                    throw new IllegalArgumentException("Cannot decode empty CSV to " + rawType.getName());
                }
                return first;
            }
            if (iterable) {
                // Preserve the full element type Argument (including type args/annotations)
                Argument<?> elementType = type.getWrappedType();
                return readIterable(type, elementType, inputStream, charset);
            }
            T first = csvObjectMapper.readValue(inputStream, charset, type);
            if (first == null) {
                throw new IllegalArgumentException("Cannot decode empty CSV to " + rawType.getName());
            }
            return first;
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to decode CSV: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private <E> T readIterable(Argument<T> type, Argument<E> elementType, InputStream inputStream, Charset charset) throws IOException {
        // For HTTP list reads, the header is present in the body. Let the backend mapper
        // read it and project onto the declared CsvHeader derived from the element type.
        CsvHeader header = deriveHeaderFromType(type, elementType);
        Iterable<E> values;
        if (header != null) {
            values = csvObjectMapper.readValues(inputStream, charset, elementType, header);
        } else {
            // Fall back to legacy behavior for types without @CsvFormat (e.g., Map, String)
            values = csvObjectMapper.readValues(inputStream, charset, elementType);
        }
        return (T) materialize(values, type.getType());
    }

    @Nullable
    private CsvHeader deriveHeaderFromType(Argument<?> type, Argument<?> elementType) {
        // Try to get columns from @CsvFormat on the element type or on the Argument itself
        CsvFormatConfig format = CsvIntrospection.formatFor(elementType);
        if (!format.columns().isEmpty()) {
            return new CsvHeader(format.columns(), format.header());
        }
        CsvFormatConfig argFormat = CsvIntrospection.formatFor(type);
        if (!argFormat.columns().isEmpty()) {
            return new CsvHeader(argFormat.columns(), argFormat.header());
        }
        return null;
    }

    private static Charset charset(@Nullable MediaType mediaType) {
        return mediaType != null ? mediaType.getCharset().orElse(CsvObjectMapper.DEFAULT_CHARSET) : CsvObjectMapper.DEFAULT_CHARSET;
    }

    /**
     * Adapts the backend's lazy {@link Iterable} to the requested collection type. A raw
     * {@link Iterable} request keeps the lazy result, while {@link java.util.List} and
     * {@link java.util.Set} requests are materialized so the returned value is assignable to the
     * declared type.
     *
     * @param values  The decoded values
     * @param rawType The requested raw type
     * @param <V>     The element type
     * @return A value assignable to the requested type
     */
    @SuppressWarnings("unchecked")
    private static <V> Object materialize(Iterable<V> values, Class<?> rawType) {
        if (!isSupportedCollection(rawType)) {
            throw new IllegalArgumentException("Cannot decode CSV to " + rawType.getName()
                + "; supported collection types are Iterable, Collection, List and Set");
        }
        if (rawType == Iterable.class) {
            return values;
        }
        // Materialize to the requested collection type.
        // List and Collection targets get an ArrayList; Set targets get a LinkedHashSet.
        if (Set.class.isAssignableFrom(rawType)) {
            LinkedHashSet<V> result = new LinkedHashSet<>();
            values.forEach(result::add);
            return result;
        }
        ArrayList<V> result = new ArrayList<>();
        values.forEach(result::add);
        return result;
    }

    private static boolean isSupportedCollection(Class<?> rawType) {
        return rawType == Iterable.class
            || rawType.isAssignableFrom(ArrayList.class)
            || rawType.isAssignableFrom(LinkedHashSet.class);
    }

    @Override
    public void writeTo(@Nullable Argument<T> type,
                        @Nullable MediaType mediaType,
                        @Nullable T object,
                        @Nullable MutableHeaders outgoingHeaders,
                        @Nullable OutputStream outputStream) throws CodecException {
        if (outputStream == null || object == null) {
            return;
        }
        if (outgoingHeaders != null) {
            outgoingHeaders.set(HttpHeaders.CONTENT_TYPE, mediaType != null ? mediaType : new MediaType("text", "csv"));
        }
        try {
            write(outputStream, type, mediaType, object);
        } catch (Exception e) {
            throw new CodecException("Failed to encode CSV: " + e.getMessage(), e);
        }
    }

    @Override
    public CloseableByteBody writePiece(ByteBodyFactory bodyFactory,
                                        HttpRequest<?> request,
                                        HttpResponse<?> response,
                                        Argument<T> type,
                                        MediaType mediaType,
                                        T object) throws CodecException {
        try {
            return bodyFactory.buffer(outputStream -> write(outputStream, type, mediaType, object));
        } catch (IOException e) {
            throw new CodecException("Failed to encode CSV: " + e.getMessage(), e);
        }
    }

    private void write(OutputStream outputStream,
                       @Nullable Argument<T> type,
                       @Nullable MediaType mediaType,
                       T object) throws IOException {
        Charset charset = charset(mediaType);
        Class<?> rawType = type != null ? type.getType() : object.getClass();
        // A bean POJO implementing Iterable is written as a single bean row, not as a list of elements.
        if (isBeanType(rawType)) {
            csvObjectMapper.writeValue(outputStream, object, charset);
            return;
        }
        if (Iterable.class.isAssignableFrom(rawType)) {
            Iterable<?> iterable = (Iterable<?>) object;
            Argument<?> elementType = type != null ? type.getWrappedType() : null;
            Class<?> elementRawType = elementType != null ? elementType.getType() : null;

            if (elementRawType != null && elementRawType != Object.class && !Map.class.isAssignableFrom(elementRawType)
                    && elementType != null && isBeanType(elementRawType)) {
                // Declared POJO element type: require @CsvFormat(columns=...) on the element type,
                // taken from the declared generic type argument. Never infer columns or element type
                // from runtime elements — heterogeneous lists cannot be reliably serialized by peeking
                // at the first element.
                CsvFormatConfig format = CsvIntrospection.formatFor(elementRawType);
                if (format.columns().isEmpty()) {
                    throw new CodecException("Cannot write CSV list without @CsvFormat(columns=...) on the element type "
                        + elementRawType.getName() + ". Please annotate the element type with @CsvFormat(columns={...}).");
                }
                CsvHeader header = new CsvHeader(format.columns(), format.header());
                @SuppressWarnings("unchecked")
                Argument<Object> arg = (Argument<Object>) elementType;
                csvObjectMapper.writeValues(outputStream, charset, arg, iterable, header);
                return;
            }

            // Map elements or untyped (Object) elements: derive columns from the first element.
            // This is the only place we inspect the first runtime element — to read map keys or
            // bean property names — never to infer a POJO element type for heterogeneous lists.
            Iterator<?> it = iterable.iterator();
            if (!it.hasNext()) {
                throw new CodecException("Cannot write an empty CSV list without column information. "
                    + "Annotate the element type with @CsvFormat(columns={...}).");
            }
            Object first = it.next();
            List<String> columns;
            CsvFormat.Header headerMode;
            if (first instanceof Map<?, ?> map && !map.isEmpty()) {
                columns = new ArrayList<>();
                for (Object key : map.keySet()) {
                    if (key != null) {
                        columns.add(key.toString());
                    }
                }
                headerMode = CsvFormat.Header.ABSENT;
            } else if (isBeanType(first.getClass())) {
                CsvFormatConfig format = CsvIntrospection.formatFor(first.getClass());
                if (format.columns().isEmpty()) {
                    throw new CodecException("Cannot write CSV list without column information. "
                        + "Annotate the element type with @CsvFormat(columns={...}).");
                }
                columns = format.columns();
                headerMode = format.header();
            } else {
                throw new CodecException("Cannot write CSV list without column information. "
                    + "Annotate the element type with @CsvFormat(columns={...}) or provide maps with string keys.");
            }
            if (columns.isEmpty()) {
                throw new CodecException("Cannot write CSV list without column information. "
                    + "Annotate the element type with @CsvFormat(columns={...}) or provide maps with string keys.");
            }
            Iterable<?> replay = getReplay(columns, first, it);
            CsvHeader header = new CsvHeader(columns, headerMode);
            @SuppressWarnings("unchecked")
            Argument<Object> arg = (Argument<Object>) (elementType != null ? elementType : Argument.of(Object.class));
            csvObjectMapper.writeValues(outputStream, charset, arg, replay, header);
        } else {
            csvObjectMapper.writeValue(outputStream, object, charset);
        }
    }

    private static Iterable<?> getReplay(List<String> columns, Object first, Iterator<?> it) {
        if (columns.isEmpty()) {
            throw new CodecException("Cannot write CSV list without column information. "
                + "Annotate the element type with @CsvFormat(columns={...}) or provide maps with string keys.");
        }
        // Replay the iterable so the peeked first element is not lost (handles one-shot iterables).
        final Object peeked = first;
        final Iterator<?> remaining = it;
        return () -> new Iterator<>() {
            private boolean firstPending = true;

            @Override
            public boolean hasNext() {
                return firstPending || remaining.hasNext();
            }

            @Override
            public Object next() {
                if (firstPending) {
                    firstPending = false;
                    return peeked;
                }
                return remaining.next();
            }
        };
    }

    @Override
    public CsvMessageHandler<T> createSpecific(Argument<T> type) {
        return new CsvMessageHandler<>((CsvObjectMapper) csvObjectMapper.createSpecific(type));
    }

    /**
     * A {@link Produces} annotation for CSV.
     *
     * @since 3.2.5
     */
    @Internal
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @Inherited
    @Produces({MediaType.TEXT_CSV})
    public @interface ProducesCsv {
    }

    /**
     * A {@link Consumes} annotation for CSV.
     *
     * @since 3.2.5
     */
    @Internal
    @Documented
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @Inherited
    @Consumes({MediaType.TEXT_CSV})
    public @interface ConsumesCsv {
    }

}
