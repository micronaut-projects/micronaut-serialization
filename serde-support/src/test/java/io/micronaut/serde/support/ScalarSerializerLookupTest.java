package io.micronaut.serde.support;

import io.micronaut.context.ApplicationContext;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.util.GeneratedSerdeWholeFloatsUtil;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A generated serializer asks, each time it is specialized, whether the serializers of the scalar types it writes
 * itself are the built-in ones. The registry resolves each scalar type once.
 */
class ScalarSerializerLookupTest {

    @Test
    void theRegistryResolvesAScalarTypeOnceForTheGeneratedSerializers() throws SerdeException {
        try (ApplicationContext ctx = ApplicationContext.run()) {
            CountingRegistry registry = new CountingRegistry(ctx);
            Argument<MyRecord> type = Argument.of(MyRecord.class);

            Serializer<? super MyRecord> first = registry.findSerializer(type).createSpecific(registry.newEncoderContext(Object.class), type);

            // MyRecord has a String, a boolean and an Object component: the generated serializer writes the first two itself
            assertTrue(first.getClass().getName().endsWith("SerdeMyRecordSerializer"), first.getClass().getName());
            assertEquals(List.of(boolean.class, Boolean.class, String.class), registry.resolved);

            // Specialized again, for another document and with the features of a bean
            registry.findSerializer(type).createSpecific(registry.newEncoderContext(Object.class), type);
            Serializer.EncoderContext withFeature = registry.newEncoderContext(Object.class)
                .withFeatures(Set.of(SerializationConfiguration.Feature.WRITE_WHOLE_FLOATS_AS_INTEGERS), Set.of());
            registry.findSerializer(type).createSpecific(withFeature, type);
            assertTrue(GeneratedSerdeWholeFloatsUtil.hasBuiltInSerializers(
                registry.newEncoderContext(Object.class),
                GeneratedSerdeWholeFloatsUtil.STRING | GeneratedSerdeWholeFloatsUtil.BOOLEAN));

            assertEquals(List.of(boolean.class, Boolean.class, String.class), registry.resolved);

            // A type that was not asked for is resolved when it is, and the others are not resolved again
            assertTrue(GeneratedSerdeWholeFloatsUtil.hasBuiltInSerializers(
                registry.newEncoderContext(Object.class),
                GeneratedSerdeWholeFloatsUtil.STRING | GeneratedSerdeWholeFloatsUtil.INT));

            assertEquals(List.of(boolean.class, Boolean.class, String.class, int.class, Integer.class), registry.resolved);
        }
    }

    @Test
    void theRegistryRemembersAScalarTypeWhoseSerializerIsNotBuiltIn() {
        try (ApplicationContext ctx = ApplicationContext.run()) {
            CountingRegistry registry = new CountingRegistry(ctx);
            registry.notBuiltIn = long.class;

            for (int i = 0; i < 3; i++) {
                assertFalse(GeneratedSerdeWholeFloatsUtil.hasBuiltInSerializers(
                    registry.newEncoderContext(Object.class), GeneratedSerdeWholeFloatsUtil.LONG));
            }

            // The wrapper is not asked for once the primitive type has answered
            assertEquals(List.of(long.class), registry.resolved);
        }
    }

    private static final class CountingRegistry extends DefaultSerdeRegistry {
        private final List<Class<?>> resolved = new ArrayList<>();
        private Class<?> notBuiltIn;

        private CountingRegistry(ApplicationContext ctx) {
            super(
                ctx,
                ctx.getBean(SerdeIntrospections.class),
                ctx.getBean(ConversionService.class),
                ctx.getBean(SerdeConfiguration.class),
                ctx.getBean(SerializationConfiguration.class),
                ctx.getBean(DeserializationConfiguration.class));
        }

        @Override
        boolean selectsSerializersByTypeAlone() {
            // It selects as the default registry does
            return true;
        }

        @Override
        boolean selectsBuiltInScalarSerializer(Argument<?> type) {
            resolved.add(type.getType());
            return type.getType() != notBuiltIn && super.selectsBuiltInScalarSerializer(type);
        }
    }
}
