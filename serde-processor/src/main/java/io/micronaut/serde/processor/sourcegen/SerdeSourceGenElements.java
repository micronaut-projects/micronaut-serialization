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
package io.micronaut.serde.processor.sourcegen;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.reflect.ReflectionUtils;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.util.GeneratedElementsSerializer;
import io.micronaut.serde.util.GeneratedSerdeExceptionUtil;
import io.micronaut.sourcegen.model.ClassTypeDef;
import io.micronaut.sourcegen.model.ExpressionDef;
import io.micronaut.sourcegen.model.MethodDef;
import io.micronaut.sourcegen.model.StatementDef;
import io.micronaut.sourcegen.model.TypeDef;
import io.micronaut.sourcegen.model.VariableDef;

import javax.lang.model.element.Modifier;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.Iterator;

/**
 * Generates the method that writes the elements of a list, shared by the bean and record serializer generators.
 *
 * @since 3.3
 */
@Internal
public final class SerdeSourceGenElements {

    /**
     * The fewest properties of a type that gets the method. HotSpot's C2 can take longer for the loop than for a call
     * of the serializer for each element where an element is small: 23% longer for a type of one decimal, and 8% for
     * one of two doubles. With three properties a list of no type that was measured takes longer.
     */
    private static final int MIN_PROPERTIES = 3;

    /**
     * The most properties of a type that gets the method. Graal inlines what writes the properties into the loop until
     * its code reaches a size, and what is left out from there on costs more than the loop saves: a list of a type of
     * seven strings takes 20% less time than with a call of the serializer for each element, and of eight strings 6%
     * more. C2 saves time for wider types too, but which of the two compiles the code isn't known here. Within the
     * range, the types found to take longer are of six or seven {@link java.math.BigDecimal}s and nothing else, 12% and
     * 5% on Graal, where C2 saves 30%.
     */
    private static final int MAX_PROPERTIES = 7;

    private static final Method ITERATOR_METHOD = ReflectionUtils.getRequiredMethod(Iterable.class, "iterator");
    private static final Method HAS_NEXT_METHOD = ReflectionUtils.getRequiredMethod(Iterator.class, "hasNext");
    private static final Method NEXT_METHOD = ReflectionUtils.getRequiredMethod(Iterator.class, "next");
    private static final Method ENCODE_NULL_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeNull");
    private static final Method ENCODE_OBJECT_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeObject", Argument.class);
    private static final Method FINISH_STRUCTURE_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "finishStructure");
    private static final Method WITH_ELEMENT_PATH_METHOD = ReflectionUtils.getRequiredMethod(
        GeneratedSerdeExceptionUtil.class,
        "withSerializationElementPath",
        SerdeException.class,
        Iterable.class,
        Argument.class,
        int.class
    );

    private SerdeSourceGenElements() {
    }

    /**
     * Whether the serializer of a type has the method. A list of a type without it is written with a call of the
     * serializer for each element.
     *
     * @param size The number of properties of the type
     * @return Whether to generate it
     */
    public static boolean isGenerated(int size) {
        return size >= MIN_PROPERTIES && size <= MAX_PROPERTIES;
    }

    /**
     * @param beanType The type of the elements
     * @return The interface of a serializer that has the method
     */
    public static TypeDef superinterface(TypeDef beanType) {
        return TypeDef.parameterized(GeneratedElementsSerializer.class, beanType);
    }

    /**
     * Generates {@link GeneratedElementsSerializer#serializeElements}, which writes what the serializer writes for an
     * object, for every element.
     *
     * @param beanType   The type of the elements
     * @param properties Writes the properties of an element
     * @return The method
     */
    public static MethodDef serializeElementsMethod(TypeDef beanType, PropertiesWriter properties) {
        return MethodDef.builder("serializeElements")
            .addModifiers(Modifier.PUBLIC)
            .overrides()
            .addParameter("encoder", TypeDef.of(Encoder.class))
            .addParameter("context", TypeDef.of(Serializer.EncoderContext.class))
            .addParameter("type", TypeDef.of(Argument.class))
            .addParameter("elementType", TypeDef.of(Argument.class))
            .addParameter("values", TypeDef.of(Iterable.class))
            .addParameter("elements", TypeDef.of(Iterable.class))
            .addThrows(TypeDef.of(IOException.class))
            .build((aThis, parameters) -> {
                VariableDef encoder = parameters.get(0);
                VariableDef context = parameters.get(1);
                VariableDef type = parameters.get(2);
                VariableDef elementType = parameters.get(3);
                VariableDef values = parameters.get(4);
                VariableDef elements = parameters.get(5);
                return ExpressionDef.constant(0).newLocal("index", index -> {
                    StatementDef loop = elements.invoke(ITERATOR_METHOD).newLocal("iterator", iterator ->
                        iterator.invoke(HAS_NEXT_METHOD).isTrue().whileLoop(StatementDef.multi(
                            iterator.invoke(NEXT_METHOD).cast(beanType).newLocal("value", value -> value.isNull().ifTrue(
                                StatementDef.multi(encoder.invoke(ENCODE_NULL_METHOD)),
                                encoder.invoke(ENCODE_OBJECT_METHOD, elementType).newLocal("objectEncoder", objectEncoder -> StatementDef.multi(
                                    properties.write(aThis, objectEncoder, context, elementType, value),
                                    objectEncoder.invoke(FINISH_STRUCTURE_METHOD)
                                ))
                            )),
                            index.assign(index.math(ExpressionDef.MathBinaryOperation.OpType.ADDITION, ExpressionDef.constant(1)))
                        )));
                    return StatementDef.doTry(loop).doCatch(ClassTypeDef.of(SerdeException.class), failure ->
                        ClassTypeDef.of(GeneratedSerdeExceptionUtil.class)
                            .invokeStatic(WITH_ELEMENT_PATH_METHOD, failure, values, type, index)
                            .doThrow());
                });
            });
    }

    /**
     * Writes the properties of an object.
     */
    @FunctionalInterface
    public interface PropertiesWriter {

        /**
         * @param aThis   The serializer
         * @param encoder The encoder of the object
         * @param context The encoder context
         * @param type    The type of the object
         * @param value   The object, in a variable of the name {@code value}
         * @return The statement
         */
        StatementDef write(VariableDef.This aThis, VariableDef encoder, VariableDef context, VariableDef type, VariableDef value);
    }
}
