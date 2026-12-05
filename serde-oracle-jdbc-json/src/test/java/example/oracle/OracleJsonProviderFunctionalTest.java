package example.oracle;

import example.oracle.BookFixture.Book;
import example.oracle.BookFixture.Edition;
import io.micronaut.context.ApplicationContext;
import io.micronaut.serde.oracle.jdbc.json.OracleJdbcJsonProviderConfiguration;
import oracle.jdbc.OracleType;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.oracle.OracleContainer;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
class OracleJsonProviderFunctionalTest {
    @Container
    private static final OracleContainer ORACLE = new OracleContainer("gvenzl/oracle-free:23.26.4-slim-faststart");

    @Test
    void nativeJsonColumnRoundTrip() throws SQLException {
        var properties = connectionProperties();
        // tag::standalone[]
        properties.setProperty("oracle.jdbc.provider.json", "micronaut-serde");
        // end::standalone[]
        roundTrip(properties, "json_value(payload, '$.edition.number')", "2");
    }

    @Test
    void nativeJsonColumnUsesApplicationSerde() throws SQLException {
        try (var context = ApplicationContext.run(Map.of("spec.edition-serde", true))) {
            var properties = connectionProperties();
            // tag::managed[]
            context.getBean(OracleJdbcJsonProviderConfiguration.class).configure(properties);
            // end::managed[]
            roundTrip(properties, "json_value(payload, '$.edition')", "edition-2");
        }
    }

    @Test
    void readsJsonProducedByOracleSql() throws SQLException {
        var properties = connectionProperties();
        properties.setProperty("oracle.jdbc.provider.json", "micronaut-serde");
        try (var connection = DriverManager.getConnection(ORACLE.getJdbcUrl(), properties);
             var query = connection.createStatement();
             var rows = query.executeQuery("""
                 SELECT JSON_OBJECT('title' VALUE 'Solaris', 'edition' VALUE JSON_OBJECT('number' VALUE 3) RETURNING JSON)
                 FROM dual
                 """)) {
            assertTrue(rows.next());
            assertEquals(new Book("Solaris", new Edition(3)), rows.getObject(1, Book.class));
        }
    }

    private static Properties connectionProperties() {
        var properties = new Properties();
        properties.setProperty("user", ORACLE.getUsername());
        properties.setProperty("password", ORACLE.getPassword());
        return properties;
    }

    private static void roundTrip(Properties properties, String editionExpression, String expectedEdition) throws SQLException {
        String table = "books_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(ORACLE.getJdbcUrl(), properties);
             var ddl = connection.createStatement()) {
            ddl.execute("CREATE TABLE " + table + " (payload JSON)");
            try {
                String insertSql = "INSERT INTO " + table + " (payload) VALUES (?)";
                String selectSql = "SELECT payload FROM " + table;
                // tag::jdbc[]
                var book = new Book("Dune", new Edition(2));
                try (var insert = connection.prepareStatement(insertSql)) {
                    insert.setObject(1, book, OracleType.JSON);
                    insert.executeUpdate();
                }
                try (var query = connection.prepareStatement(selectSql);
                     var rows = query.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(book, rows.getObject(1, Book.class));
                }
                // end::jdbc[]
                try (var rows = ddl.executeQuery("SELECT " + editionExpression + " FROM " + table)) {
                    assertTrue(rows.next());
                    assertEquals(expectedEdition, rows.getString(1));
                }
                ddl.executeUpdate("INSERT INTO " + table + " (payload) VALUES (NULL)");
                try (var rows = ddl.executeQuery("SELECT payload, CASE WHEN payload IS NULL THEN 1 ELSE 0 END FROM " + table + " ORDER BY 2")) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(2));
                    assertEquals(book, rows.getObject(1, Book.class));
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(2));
                    assertNull(rows.getObject(1));
                    assertTrue(rows.wasNull());
                }
            } finally {
                ddl.execute("DROP TABLE " + table + " PURGE");
            }
        }
    }
}
