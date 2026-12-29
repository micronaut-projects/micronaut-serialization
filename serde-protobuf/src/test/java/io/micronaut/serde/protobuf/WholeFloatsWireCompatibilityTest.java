package io.micronaut.serde.protobuf;

import io.micronaut.context.ApplicationContext;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.config.SerializationConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The wire type of a Protocol Buffers field follows its declared type: a {@code double} field written as a
 * varint is skipped by a reader of the schema. {@code WRITE_WHOLE_FLOATS_AS_INTEGERS} therefore leaves the
 * encoding of this format alone, for the generated and for the runtime serializers.
 */
class WholeFloatsWireCompatibilityTest {

    private static final String FEATURE = "micronaut.serde.serialization.write-whole-floats-as-integers";
    private static final String RUNTIME_SERIALIZERS = "micronaut.serde.serialization.disable-generated-serializer";
    private static final String UNWRAPPED = "micronaut.serde.serialization.write-single-elem-arrays-unwrapped";

    private static ApplicationContext plainContext;
    private static ApplicationContext wholeFloatsContext;
    private static ApplicationContext runtimeWholeFloatsContext;
    private static ProtobufMapper plain;
    private static ProtobufMapper wholeFloats;
    private static ProtobufMapper runtimeWholeFloats;

    @BeforeAll
    static void setup() {
        plainContext = ApplicationContext.run();
        wholeFloatsContext = ApplicationContext.run(Map.of(FEATURE, true));
        runtimeWholeFloatsContext = ApplicationContext.run(Map.of(FEATURE, true, RUNTIME_SERIALIZERS, true));
        plain = plainContext.getBean(ProtobufMapper.class);
        wholeFloats = wholeFloatsContext.getBean(ProtobufMapper.class);
        runtimeWholeFloats = runtimeWholeFloatsContext.getBean(ProtobufMapper.class);
    }

    @AfterAll
    static void cleanup() {
        plainContext.close();
        wholeFloatsContext.close();
        runtimeWholeFloatsContext.close();
    }

    @Test
    void theFeatureIsOn() {
        assertTrue(wholeFloatsContext.getBean(SerializationConfiguration.class).writeWholeFloatsAsIntegers());
        assertTrue(runtimeWholeFloatsContext.getBean(SerializationConfiguration.class).writeWholeFloatsAsIntegers());
    }

    @Test
    void primitiveFloatAndDoubleKeepTheirWireTypes() throws Exception {
        assertSameBytesAndValue(ScalarModels.Primitives.class,
            new ScalarModels.Primitives(true, (byte) 1, (short) 2, 'c', 3, 4L, 900f, 900d, "text", new byte[] {1}),
            false);
    }

    @Test
    void boxedFloatAndDoubleKeepTheirWireTypes() throws Exception {
        assertSameBytesAndValue(ScalarModels.Boxed.class,
            new ScalarModels.Boxed(true, (byte) 1, (short) 2, 'c', 3, 4L, 900f, 900d),
            true);
    }

    @Test
    void anOptionalDoubleKeepsItsWireType() throws Exception {
        assertSameBytesAndValue(ScalarModels.Optionals.class,
            new ScalarModels.Optionals(Optional.of("text"), OptionalInt.of(1), OptionalLong.of(2L), OptionalDouble.of(900d)),
            true);
    }

    @Test
    void theElementsOfAListKeepTheirWireType() throws Exception {
        assertSameBytesAndValue(ShapeModels.AsList.class,
            new ShapeModels.AsList(List.of("a"), List.of(1), List.of(900d, 0.5d, -0d), List.of(true), List.of(), List.of()),
            true);
    }

    @Test
    void theElementsOfAListKeepTheirWireTypeWhenSingleElementArraysAreUnwrapped() throws Exception {
        // Unwrapping writes the list into a buffer first, which has to answer what this encoder answers.
        try (ApplicationContext unwrappedContext = ApplicationContext.run(Map.of(UNWRAPPED, true));
             ApplicationContext bothContext = ApplicationContext.run(Map.of(UNWRAPPED, true, FEATURE, true))) {
            ProtobufMapper unwrapped = unwrappedContext.getBean(ProtobufMapper.class);
            ProtobufMapper both = bothContext.getBean(ProtobufMapper.class);
            Argument<ShapeModels.AsList> argument = Argument.of(ShapeModels.AsList.class);
            ShapeModels.AsList value = new ShapeModels.AsList(List.of("a", "b"), List.of(1, 2), List.of(1d, 2d),
                List.of(true, false), List.of(), List.of());
            byte[] expected = unwrapped.writeValueAsBytes(argument, value);
            byte[] withFeature = both.writeValueAsBytes(argument, value);
            assertArrayEquals(expected, withFeature);
            assertEquals(value.wides(), both.readValue(withFeature, argument).wides());
        }
    }

    @Test
    void theElementsOfAnArrayKeepTheirWireType() throws Exception {
        ShapeModels.AsArray value = new ShapeModels.AsArray(new String[] {"a"}, new int[] {1}, new double[] {900d, 0.5d},
            new boolean[] {true}, new Address[0]);
        byte[] expected = plain.writeValueAsBytes(Argument.of(ShapeModels.AsArray.class), value);
        assertArrayEquals(expected, wholeFloats.writeValueAsBytes(Argument.of(ShapeModels.AsArray.class), value));
        assertArrayEquals(expected, runtimeWholeFloats.writeValueAsBytes(Argument.of(ShapeModels.AsArray.class), value));
        assertArrayEquals(value.wides(), wholeFloats.readValue(expected, Argument.of(ShapeModels.AsArray.class)).wides());
    }

    private static <T> void assertSameBytesAndValue(Class<T> type, T value, boolean comparable) throws Exception {
        Argument<T> argument = Argument.of(type);
        byte[] expected = plain.writeValueAsBytes(argument, value);
        byte[] generated = wholeFloats.writeValueAsBytes(argument, value);
        byte[] runtime = runtimeWholeFloats.writeValueAsBytes(argument, value);
        assertArrayEquals(expected, generated, "the generated serializers change the bytes of " + type.getSimpleName());
        assertArrayEquals(expected, runtime, "the runtime serializers change the bytes of " + type.getSimpleName());
        if (comparable) {
            assertEquals(value, plain.readValue(generated, argument));
            assertEquals(value, wholeFloats.readValue(runtime, argument));
        }
    }
}
