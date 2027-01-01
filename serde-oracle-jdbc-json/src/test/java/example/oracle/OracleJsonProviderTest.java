package example.oracle;

import example.oracle.BookFixture.Book;
import example.oracle.BookFixture.Edition;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.beans.exceptions.IntrospectionException;
import io.micronaut.serde.oracle.jdbc.json.OracleJdbcJsonProviderConfiguration;
import oracle.jdbc.spi.JsonProvider;
import oracle.jdbc.spi.OsonConverter;
import oracle.sql.json.OracleJsonFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Properties;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OracleJsonProviderTest {
    private final OracleJsonFactory factory = new OracleJsonFactory();
    private final JsonProvider provider = ServiceLoader.load(JsonProvider.class).stream()
        .map(ServiceLoader.Provider::get)
        .filter(p -> "micronaut-serde".equals(p.getName()))
        .findFirst().orElseThrow();

    @Test
    void standaloneMapperConvertsDriverEvents() {
        var converter = provider.getOsonConverter(Map.of());
        var book = new Book("Dune", new Edition(1));
        assertEquals(book, read(converter, write(converter, book), Book.class));
        assertNull(converter.deserialize(null, Book.class));
        assertEquals(factory.createNull(), factory.createJsonBinaryValue(ByteBuffer.wrap(write(converter, null))));
        assertNull(read(converter, write(converter, null), Book.class));
        assertInstanceOf(IOException.class,
            assertThrows(IllegalStateException.class, () -> write(converter, new ObjectWithoutSerde())).getCause());
        assertInstanceOf(IntrospectionException.class,
            assertThrows(IllegalStateException.class, () -> read(converter, write(converter, book), ObjectWithoutSerde.class)).getCause());
    }

    @Test
    void mapperSelectionIsScopedToTheApplicationContext() {
        var parameter = provider.getParameters().iterator().next();
        var properties = new Properties();
        var other = new Properties();
        try (var first = ApplicationContext.run(Map.of("spec.edition-serde", true))) {
            first.getBean(OracleJdbcJsonProviderConfiguration.class).configure(properties);
            try (var second = ApplicationContext.run()) {
                second.getBean(OracleJdbcJsonProviderConfiguration.class).configure(other);
                var standard = provider.getOsonConverter(Map.of(parameter, other.getProperty("oracle.jdbc.provider.json.mapper")));
                assertEquals(new Edition(1), read(standard, write(standard, new Edition(1)), Edition.class));
            }
            assertThrows(IllegalArgumentException.class, () ->
                provider.getOsonConverter(Map.of(parameter, other.getProperty("oracle.jdbc.provider.json.mapper"))));
            var configured = provider.getOsonConverter(Map.of(parameter, properties.getProperty("oracle.jdbc.provider.json.mapper")));
            byte[] encoded = write(configured, new Edition(2));
            assertEquals("edition-2", factory.createJsonBinaryValue(ByteBuffer.wrap(encoded)).asJsonString().getString());
            assertEquals(new Edition(2), read(configured, encoded, Edition.class));
        }
    }

    private byte[] write(OsonConverter converter, @Nullable Object value) {
        var bytes = new ByteArrayOutputStream();
        try (var generator = factory.createJsonBinaryGenerator(bytes)) {
            converter.serialize(generator, value);
        }
        return bytes.toByteArray();
    }

    private @Nullable Object read(OsonConverter converter, byte[] document, Class<?> type) {
        try (var parser = factory.createJsonBinaryParser(ByteBuffer.wrap(document))) {
            return converter.deserialize(parser, type);
        }
    }

    private static final class ObjectWithoutSerde {
    }
}
