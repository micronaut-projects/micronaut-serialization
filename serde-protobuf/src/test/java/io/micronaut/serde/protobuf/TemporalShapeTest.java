package io.micronaut.serde.protobuf;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.annotation.Serdeable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Date and time values with a numeric {@code @JsonFormat} shape are written by serdes that read them back as text, so
 * an integer they write has to come back as its text.
 */
class TemporalShapeTest {

    private static ApplicationContext context;
    private static ProtobufMapper mapper;

    @BeforeAll
    static void setup() {
        context = ApplicationContext.run();
        mapper = context.getBean(ProtobufMapper.class);
    }

    @AfterAll
    static void cleanup() {
        context.close();
    }

    @Serdeable
    record Shapes(@JsonFormat(shape = JsonFormat.Shape.NUMBER_INT) Duration millis,
                  @JsonFormat(shape = JsonFormat.Shape.NUMBER) Duration seconds,
                  @JsonFormat(shape = JsonFormat.Shape.NUMBER_INT) Instant instant) {
    }

    @Test
    void numericShapesRoundTrip() throws Exception {
        var value = new Shapes(Duration.ofMillis(123456), Duration.ofSeconds(123, 456789123), Instant.ofEpochMilli(123456));

        assertEquals(value, roundTrip(value));
    }

    @Test
    void negativeIntegersRoundTrip() throws Exception {
        var value = new Shapes(Duration.ofMillis(-123456), Duration.ofSeconds(-123, 456789123), Instant.ofEpochMilli(-123456));

        assertEquals(value, roundTrip(value));
    }

    private static Shapes roundTrip(Shapes value) throws Exception {
        byte[] payload = mapper.writeValueAsBytes(Argument.of(Shapes.class), value);
        return mapper.readValue(payload, Argument.of(Shapes.class));
    }
}
