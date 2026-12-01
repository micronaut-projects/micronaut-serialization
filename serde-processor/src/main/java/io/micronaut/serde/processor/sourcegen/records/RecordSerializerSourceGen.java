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
package io.micronaut.serde.processor.sourcegen.records;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.reflect.ReflectionUtils;
import io.micronaut.core.type.Argument;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.context.annotation.Prototype;
import io.micronaut.inject.ast.ClassElement;
import io.micronaut.inject.ast.MethodElement;
import io.micronaut.inject.ast.PropertyElement;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.KeyDescriptor;
import io.micronaut.serde.Keys;
import io.micronaut.serde.KeysAwareEncoder;
import io.micronaut.serde.ObjectSerializer;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.processor.sourcegen.SerdeInclusionSourceGen;
import io.micronaut.serde.processor.sourcegen.SerdeSourceGenClassNaming;
import io.micronaut.serde.processor.sourcegen.SerdeSourceGenNames;
import io.micronaut.serde.processor.sourcegen.SerdeSourceGenPropertyOrder;
import io.micronaut.serde.processor.sourcegen.SerdeSourceGenRecursion;
import io.micronaut.serde.processor.sourcegen.SerdeWholeFloatsSourceGen;
import io.micronaut.serde.util.GeneratedSerdeExceptionUtil;
import io.micronaut.serde.util.GeneratedSerdeFallbackUtil;
import io.micronaut.serde.util.GeneratedSerdeLazyUtil;
import io.micronaut.serde.util.GeneratedSerde;
import io.micronaut.sourcegen.model.AnnotationDef;
import io.micronaut.sourcegen.model.ClassDef;
import io.micronaut.sourcegen.model.ClassTypeDef;
import io.micronaut.sourcegen.model.ExpressionDef;
import io.micronaut.sourcegen.model.FieldDef;
import io.micronaut.sourcegen.model.MethodDef;
import io.micronaut.sourcegen.model.ParameterDef;
import io.micronaut.sourcegen.model.StatementDef;
import io.micronaut.sourcegen.model.TypeDef;
import io.micronaut.sourcegen.model.VariableDef;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Generated;
import javax.lang.model.element.Modifier;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Generates optimized source serializers for records.
 */
public final class RecordSerializerSourceGen {
    private static final String CONTEXT_PARAMETER = "context";
    private static final String ENCODER_LOCAL = "encoder";
    private static final String KEYS_AWARE_ENCODER_LOCAL = "keysAwareEncoder";
    private static final String VALUE_PARAMETER = "value";
    private static final String VALUE_LOCAL_PREFIX = "value";
    private static final String GENERATED_VALUE_MEMBER = "value";
    private static final String NULLAWAY_WARNING = "NullAway";
    private static final String KEYS_FIELD = "KEYS";

    private static final TypeDef ARGUMENT_TYPE = TypeDef.of(Argument.class);
    private static final TypeDef SERIALIZER_TYPE = TypeDef.of(Serializer.class);
    private static final TypeDef STRING_TYPE = TypeDef.of(String.class);
    private static final ClassTypeDef KEYS_TYPE = ClassTypeDef.of(Keys.class);
    private static final ClassTypeDef KEY_DESCRIPTOR_TYPE = ClassTypeDef.of(KeyDescriptor.class);
    private static final int SERIALIZE_CHUNK_THRESHOLD = 64;
    private static final int SERIALIZE_CHUNK_SIZE = 32;
    private static final ClassTypeDef KEYS_AWARE_ENCODER_TYPE = ClassTypeDef.of(KeysAwareEncoder.class);

    private static final Method SERIALIZE_METHOD = ReflectionUtils.getRequiredMethod(
        Serializer.class,
        "serialize",
        Encoder.class,
        Serializer.EncoderContext.class,
        Argument.class,
        Object.class
    );
    private static final Method LAZY_SERIALIZER_METHOD = ReflectionUtils.getRequiredMethod(
        GeneratedSerdeLazyUtil.class,
        "lazySerializer",
        Serializer.EncoderContext.class,
        Argument.class
    );
    private static final Method FIND_SERIALIZER_METHOD = ReflectionUtils.getRequiredMethod(Serializer.EncoderContext.class, "findSerializer", Argument.class);
    private static final Method CREATE_SPECIFIC_SERIALIZER_METHOD = ReflectionUtils.getRequiredMethod(
        Serializer.class,
        "createSpecific",
        Serializer.EncoderContext.class,
        Argument.class
    );
    private static final Method WITH_RUNTIME_FALLBACK_SERIALIZER_METHOD = ReflectionUtils.getRequiredMethod(
        GeneratedSerdeFallbackUtil.class,
        "withWholeFloatsRuntimeObjectFallback",
        Serializer.class,
        Serializer.EncoderContext.class,
        Argument.class,
        boolean.class,
        boolean.class
    );
    private static final Method KEYS_CREATE_METHOD = ReflectionUtils.getRequiredMethod(Keys.class, "create", String[].class);
    private static final Method KEYS_CREATE_WITH_METADATA_METHOD = ReflectionUtils.getRequiredMethod(Keys.class, "createWithMetadata", KeyDescriptor[].class);
    private static final Method KEY_DESCRIPTOR_CREATE_METHOD = ReflectionUtils.getRequiredMethod(KeyDescriptor.class, "create", String.class, String[].class);
    private static final Method ENCODE_OBJECT_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeObject", Argument.class);
    private static final Method KEYS_AWARE_ENCODER_OF_METHOD = ReflectionUtils.getRequiredMethod(KeysAwareEncoder.class, "of", Encoder.class);
    private static final Method ENCODE_KEY_KEYS_METHOD = ReflectionUtils.getRequiredMethod(KeysAwareEncoder.class, "encodeKey", Keys.class, int.class);
    private static final Method ENCODE_STRING_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeString", String.class);
    private static final Method ENCODE_BOOLEAN_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeBoolean", boolean.class);
    private static final Method ENCODE_BYTE_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeByte", byte.class);
    private static final Method ENCODE_SHORT_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeShort", short.class);
    private static final Method ENCODE_CHAR_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeChar", char.class);
    private static final Method ENCODE_INT_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeInt", int.class);
    private static final Method ENCODE_LONG_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeLong", long.class);
    private static final Method ENCODE_FLOAT_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeFloat", float.class);
    private static final Method ENCODE_DOUBLE_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeDouble", double.class);
    private static final Method ENCODE_BIG_INTEGER_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeBigInteger", java.math.BigInteger.class);
    private static final Method ENCODE_BIG_DECIMAL_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeBigDecimal", java.math.BigDecimal.class);
    private static final Method ENCODE_NULL_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "encodeNull");
    private static final Method FINISH_STRUCTURE_METHOD = ReflectionUtils.getRequiredMethod(Encoder.class, "finishStructure");
    private static final Method WITH_PROPERTY_PATH_THROWABLE_METHOD = ReflectionUtils.getRequiredMethod(
        GeneratedSerdeExceptionUtil.class,
        "withSerializationPropertyPath",
        Throwable.class,
        Argument.class,
        Argument.class
    );

    private SerdeWholeFloatsSourceGen.Mode wholeFloats = SerdeWholeFloatsSourceGen.Mode.CONTEXT;
    private boolean doubleProperties;
    private boolean floatProperties;

    public ClassDef generate(ClassElement element, RecordSerdeShape recordSerdeShape) {
        wholeFloats = SerdeWholeFloatsSourceGen.mode(element.getAnnotationMetadata());
        // A component whose inclusion is NEVER is not written by the runtime serializer either. The getter
        // methods are written after the components, and a property order places both alike.
        recordSerdeShape = new RecordSerdeShape(
            recordSerdeShape.canonicalConstructor(),
            SerdeSourceGenPropertyOrder.order(
                element,
                Stream.concat(recordSerdeShape.components().stream(), recordSerdeShape.getterMethods().stream())
                    .filter(component -> component.include() != SerdeConfig.SerInclude.NEVER)
                    .toList(),
                RecordSerdeShape.RecordComponent::serializedName,
                RecordSerdeShape.RecordComponent::name,
                RecordSerializerSourceGen::isXmlAttribute
            )
        );
        TypeDef recordTypeDef = TypeDef.of(element);
        ClassTypeDef serializerClassTypeDef = ClassTypeDef.of(SerdeSourceGenClassNaming.generatedSerializerClassName(element));
        Map<String, String> keyFieldNames = new LinkedHashMap<>();
        Map<String, String> argumentFieldNames = new LinkedHashMap<>();
        Map<String, String> serializerFieldNames = new LinkedHashMap<>();
        List<FieldDef> fields = new ArrayList<>();

        int index = 0;
        for (RecordSerdeShape.RecordComponent component : recordSerdeShape.components()) {
            String keyFieldName = indexedName("KEY", index);
            String argumentFieldName = indexedName("ARGUMENT", index);
            keyFieldNames.put(component.serializedName(), keyFieldName);
            argumentFieldNames.put(component.serializedName(), argumentFieldName);

            fields.add(FieldDef.builder(keyFieldName, STRING_TYPE)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer(ExpressionDef.constant(component.serializedName()))
                .build());
            fields.add(FieldDef.builder(argumentFieldName, ARGUMENT_TYPE)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer(RecordSerdeSourceGenUtils.argumentExpression(
                    component.type(),
                    serializerClassTypeDef.getStaticField(keyFieldName, STRING_TYPE)
                ))
                .build());
            if (scalarEncoderMethod(component.type()) == null) {
                String serializerFieldName = RecordSerdeSourceGenUtils.localName("serializer", index);
                serializerFieldNames.put(component.serializedName(), serializerFieldName);
                fields.add(FieldDef.builder(serializerFieldName, SERIALIZER_TYPE)
                    .addModifiers(Modifier.PRIVATE, Modifier.FINAL)
                    .build());
            }
            index++;
        }
        if (!keyFieldNames.isEmpty()) {
            fields.add(FieldDef.builder(KEYS_FIELD, KEYS_TYPE)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer(keysCreateExpression(serializerClassTypeDef, recordSerdeShape.components(), new ArrayList<>(keyFieldNames.values())))
                .build());
        }
        // The active inclusion is resolved once per serializer, never per component and per document,
        // and only when a component defers to the runtime configuration
        boolean inclusionAware = recordSerdeShape.components().stream().anyMatch(component -> component.include() == null);
        boolean constructorRequired = !recordSerdeShape.components().isEmpty();
        if (inclusionAware) {
            fields.addAll(SerdeInclusionSourceGen.fields());
        }
        // Whether whole floats are written as integers is resolved once per serializer as well, and only when
        // the type does not decide it and has a property that the serializer writes itself
        doubleProperties = recordSerdeShape.components().stream().anyMatch(item -> SerdeWholeFloatsSourceGen.isDouble(item.type()));
        floatProperties = recordSerdeShape.components().stream().anyMatch(item -> SerdeWholeFloatsSourceGen.isFloat(item.type()));
        boolean wholeFloatsAware = wholeFloats == SerdeWholeFloatsSourceGen.Mode.CONTEXT && (doubleProperties || floatProperties);
        if (wholeFloatsAware) {
            fields.add(SerdeWholeFloatsSourceGen.field());
        }
        ClassDef.ClassDefBuilder classDefBuilder = ClassDef.builder(SerdeSourceGenClassNaming.generatedSerializerClassName(element))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addAnnotation(Prototype.class)
            // Generated serdes are not API: their constructors follow the generator, not the type
            .addAnnotation(Internal.class)
            .addAnnotation(AnnotationDef.builder(Generated.class)
                .addMember(GENERATED_VALUE_MEMBER, "Micronaut")
                .build())
            // Generated serdes keep the runtime null semantics, which NullAway can reject in a null-marked package
            .addAnnotation(AnnotationDef.builder(SuppressWarnings.class)
                .addMember(GENERATED_VALUE_MEMBER, NULLAWAY_WARNING)
                .build())
            .addSuperinterface(TypeDef.parameterized(Serializer.class, recordTypeDef))
            .addSuperinterface(TypeDef.parameterized(ObjectSerializer.class, recordTypeDef))
            .addSuperinterface(TypeDef.of(GeneratedSerde.class))
            .addFields(fields)
            .addMethod(generateCreateSpecificMethod(recordTypeDef))
            .addMethod(generateSerializeMethod(recordTypeDef))
            .addMethod(generateSerializeIntoMethod(recordTypeDef, serializerClassTypeDef, recordSerdeShape, argumentFieldNames, serializerFieldNames))
            .addMethods(generateSerializeChunkMethods(recordTypeDef, serializerClassTypeDef, recordSerdeShape, argumentFieldNames, serializerFieldNames));
        if (constructorRequired) {
            classDefBuilder.addMethod(generateConstructor(
                element,
                recordTypeDef,
                serializerClassTypeDef,
                recordSerdeShape,
                argumentFieldNames,
                serializerFieldNames,
                inclusionAware,
                wholeFloatsAware
            ));
        }

        return classDefBuilder.build();
    }

    private MethodDef generateConstructor(ClassElement element,
                                          TypeDef recordTypeDef,
                                          ClassTypeDef serializerClassTypeDef,
                                          RecordSerdeShape recordSerdeShape,
                                          Map<String, String> argumentFieldNames,
                                          Map<String, String> serializerFieldNames,
                                          boolean inclusionAware,
                                          boolean wholeFloatsAware) {
        MethodDef.MethodDefBuilder constructorBuilder = MethodDef.constructor()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(parameter(CONTEXT_PARAMETER, TypeDef.of(Serializer.EncoderContext.class)))
            .addParameter(parameter("type", TypeDef.parameterized(Argument.class, TypeDef.wildcardSubtypeOf(recordTypeDef))))
            .addThrows(TypeDef.of(SerdeException.class));
        return constructorBuilder.build((aThis, methodParameters) -> {
            List<StatementDef> statements = new ArrayList<>();
            VariableDef.MethodParameter context = methodParameters.get(0);
            if (inclusionAware) {
                statements.addAll(SerdeInclusionSourceGen.resolveStatements(aThis, context));
            }
            if (wholeFloatsAware) {
                statements.add(SerdeWholeFloatsSourceGen.resolveStatement(aThis, context));
            }
            // A type that sets the feature creates the serializers of its properties with it, as the runtime
            // serializer does, so that the values the type holds are written as the type is
            ExpressionDef propertyContext = context;
            if (wholeFloats != SerdeWholeFloatsSourceGen.Mode.CONTEXT && !serializerFieldNames.isEmpty()) {
                StatementDef.DefineAndAssign featureContextDef = SerdeWholeFloatsSourceGen.featureContext(wholeFloats, context)
                    .newLocal("featureContext");
                statements.add(featureContextDef);
                propertyContext = featureContextDef.variable();
            }
            SerdeSourceGenRecursion recursion = new SerdeSourceGenRecursion(element);
            for (Map.Entry<String, String> serializerFieldEntry : serializerFieldNames.entrySet()) {
                String componentName = serializerFieldEntry.getKey();
                String serializerFieldName = serializerFieldEntry.getValue();
                ExpressionDef argumentExpression = serializerClassTypeDef.getStaticField(required(argumentFieldNames, componentName), ARGUMENT_TYPE);
                ExpressionDef serializerExpression;
                if (isSelfReferentialComponent(element, recordSerdeShape, componentName)) {
                    serializerExpression = ClassTypeDef.of(GeneratedSerdeFallbackUtil.class)
                        .invokeStatic(
                            WITH_RUNTIME_FALLBACK_SERIALIZER_METHOD,
                            aThis,
                            propertyContext,
                            argumentExpression,
                            SerdeWholeFloatsSourceGen.checksSerializer(wholeFloats, aThis, doubleProperties),
                            SerdeWholeFloatsSourceGen.checksSerializer(wholeFloats, aThis, floatProperties)
                        );
                } else if (isIndirectlyRecursiveComponent(recursion, recordSerdeShape, componentName)) {
                    serializerExpression = ClassTypeDef.of(GeneratedSerdeLazyUtil.class).invokeStatic(LAZY_SERIALIZER_METHOD, propertyContext, argumentExpression);
                } else {
                    serializerExpression = propertyContext.invoke(FIND_SERIALIZER_METHOD, argumentExpression)
                        .invoke(CREATE_SPECIFIC_SERIALIZER_METHOD, propertyContext, argumentExpression);
                }
                statements.add(aThis.field(serializerFieldName, SERIALIZER_TYPE).put(
                    serializerExpression
                ));
            }
            return StatementDef.multi(statements);
        });
    }

    private MethodDef generateCreateSpecificMethod(TypeDef recordTypeDef) {
        return MethodDef.builder("createSpecific")
            .addModifiers(Modifier.PUBLIC)
            .overrides()
            .returns(TypeDef.parameterized(Serializer.class, recordTypeDef))
            .addParameter(CONTEXT_PARAMETER, TypeDef.of(Serializer.EncoderContext.class))
            .addParameter("type", TypeDef.parameterized(Argument.class, TypeDef.wildcardSubtypeOf(recordTypeDef)))
            .addThrows(TypeDef.of(SerdeException.class))
            .build((aThis, methodParameters) -> {
                VariableDef.MethodParameter context = methodParameters.get(0);
                VariableDef.MethodParameter type = methodParameters.get(1);
                return ClassTypeDef.of(GeneratedSerdeFallbackUtil.class)
                    .invokeStatic(
                        WITH_RUNTIME_FALLBACK_SERIALIZER_METHOD,
                        aThis,
                        context,
                        type,
                        SerdeWholeFloatsSourceGen.checksSerializer(wholeFloats, aThis, doubleProperties),
                        SerdeWholeFloatsSourceGen.checksSerializer(wholeFloats, aThis, floatProperties)
                    )
                    .cast(TypeDef.parameterized(Serializer.class, recordTypeDef))
                    .returning();
            });
    }

    private MethodDef generateSerializeMethod(TypeDef recordTypeDef) {
        return MethodDef.builder("serialize")
            .addModifiers(Modifier.PUBLIC)
            .overrides()
            .addParameter(ENCODER_LOCAL, TypeDef.of(Encoder.class))
            .addParameter(CONTEXT_PARAMETER, TypeDef.of(Serializer.EncoderContext.class))
            .addParameter("type", TypeDef.of(Argument.class))
            .addParameter(VALUE_PARAMETER, recordTypeDef)
            .addThrows(TypeDef.of(IOException.class))
            .build((aThis, methodParameters) -> {
                VariableDef.MethodParameter encoder = methodParameters.get(0);
                VariableDef.MethodParameter context = methodParameters.get(1);
                VariableDef.MethodParameter type = methodParameters.get(2);
                VariableDef.MethodParameter value = methodParameters.get(3);

                List<StatementDef> objectStatements = new ArrayList<>();
                StatementDef.DefineAndAssign objectEncoderDef = encoder.invoke(ENCODE_OBJECT_METHOD, type).newLocal("objectEncoder");
                objectStatements.add(objectEncoderDef);
                objectStatements.add(aThis.invoke("serializeInto", TypeDef.VOID, objectEncoderDef.variable(), context, type, value));
                objectStatements.add(objectEncoderDef.variable().invoke(FINISH_STRUCTURE_METHOD));

                return StatementDef.multi(objectStatements);
            });
    }

    private MethodDef generateSerializeIntoMethod(TypeDef recordTypeDef,
                                                  ClassTypeDef serializerClassTypeDef,
                                                  RecordSerdeShape recordSerdeShape,
                                                  Map<String, String> argumentFieldNames,
                                                  Map<String, String> serializerFieldNames) {
        return MethodDef.builder("serializeInto")
            .addModifiers(Modifier.PUBLIC)
            .overrides()
            .addParameter(ENCODER_LOCAL, TypeDef.of(Encoder.class))
            .addParameter(CONTEXT_PARAMETER, TypeDef.of(Serializer.EncoderContext.class))
            .addParameter("type", TypeDef.of(Argument.class))
            .addParameter(VALUE_PARAMETER, recordTypeDef)
            .addThrows(TypeDef.of(IOException.class))
            .build((aThis, methodParameters) -> {
                VariableDef.MethodParameter encoder = methodParameters.get(0);
                VariableDef.MethodParameter context = methodParameters.get(1);
                VariableDef.MethodParameter type = methodParameters.get(2);
                VariableDef.MethodParameter value = methodParameters.get(3);
                if (recordSerdeShape.components().isEmpty()) {
                    return StatementDef.multi(serializeIntoStatements(
                        aThis,
                        serializerClassTypeDef,
                        encoder,
                        encoder,
                        context,
                        type,
                        value,
                        recordSerdeShape,
                        argumentFieldNames,
                        serializerFieldNames,
                        0,
                        0
                    ));
                }
                int size = recordSerdeShape.components().size();
                if (size > SERIALIZE_CHUNK_THRESHOLD) {
                    return KEYS_AWARE_ENCODER_TYPE.invokeStatic(KEYS_AWARE_ENCODER_OF_METHOD, encoder)
                        .newLocal(KEYS_AWARE_ENCODER_LOCAL, keysAwareEncoder -> {
                            List<StatementDef> chunkCalls = new ArrayList<>();
                            for (int from = 0; from < size; from += SERIALIZE_CHUNK_SIZE) {
                                chunkCalls.add(aThis.invoke(serializeChunkMethodName(from), TypeDef.VOID, encoder, keysAwareEncoder, context, type, value));
                            }
                            return StatementDef.multi(chunkCalls);
                        });
                }
                return KEYS_AWARE_ENCODER_TYPE.invokeStatic(KEYS_AWARE_ENCODER_OF_METHOD, encoder)
                    .newLocal(KEYS_AWARE_ENCODER_LOCAL, keysAwareEncoder -> StatementDef.multi(serializeIntoStatements(
                            aThis,
                            serializerClassTypeDef,
                            encoder,
                            keysAwareEncoder,
                            context,
                            type,
                            value,
                            recordSerdeShape,
                            argumentFieldNames,
                            serializerFieldNames,
                            0,
                            size
                        ))
                    );
            });
    }

    @SuppressWarnings("java:S107")
    private List<StatementDef> serializeIntoStatements(VariableDef.This aThis,
                                                       ClassTypeDef serializerClassTypeDef,
                                                       VariableDef valueEncoder,
                                                       VariableDef keyEncoder,
                                                       VariableDef.MethodParameter context,
                                                       VariableDef.MethodParameter type,
                                                       VariableDef.MethodParameter value,
                                                       RecordSerdeShape recordSerdeShape,
                                                       Map<String, String> argumentFieldNames,
                                                       Map<String, String> serializerFieldNames,
                                                       int from,
                                                       int to) {
        List<RecordSerdeShape.RecordComponent> items = recordSerdeShape.components();
        List<StatementDef> statements = new ArrayList<>(to - from);
        for (int index = from; index < to; index++) {
            statements.add(serializeComponent(
                aThis,
                serializerClassTypeDef,
                valueEncoder,
                keyEncoder,
                context,
                type,
                value,
                items.get(index),
                index,
                argumentFieldNames,
                serializerFieldNames
            ));
        }
        return statements;
    }

    /**
     * HotSpot does not JIT-compile a method of more than 8000 bytes of bytecode, and a generated
     * property write takes about 70 bytes. The properties of a wide type are written by helper
     * methods of {@value #SERIALIZE_CHUNK_SIZE} properties each, so every method stays compilable.
     */
    @SuppressWarnings("java:S107")
    private List<MethodDef> generateSerializeChunkMethods(TypeDef recordTypeDef,
                                                          ClassTypeDef serializerClassTypeDef,
                                                          RecordSerdeShape recordSerdeShape,
                                                          Map<String, String> argumentFieldNames,
                                                          Map<String, String> serializerFieldNames) {
        int size = recordSerdeShape.components().size();
        if (size <= SERIALIZE_CHUNK_THRESHOLD) {
            return List.of();
        }
        List<MethodDef> methods = new ArrayList<>();
        for (int from = 0; from < size; from += SERIALIZE_CHUNK_SIZE) {
            int chunkFrom = from;
            int chunkTo = Math.min(size, from + SERIALIZE_CHUNK_SIZE);
            methods.add(MethodDef.builder(serializeChunkMethodName(chunkFrom))
                .addModifiers(Modifier.PRIVATE)
                .addParameter(ENCODER_LOCAL, TypeDef.of(Encoder.class))
                .addParameter(KEYS_AWARE_ENCODER_LOCAL, KEYS_AWARE_ENCODER_TYPE)
                .addParameter(CONTEXT_PARAMETER, TypeDef.of(Serializer.EncoderContext.class))
                .addParameter("type", TypeDef.of(Argument.class))
                .addParameter(VALUE_PARAMETER, recordTypeDef)
                .addThrows(TypeDef.of(IOException.class))
                .build((aThis, methodParameters) -> StatementDef.multi(serializeIntoStatements(
                    aThis,
                    serializerClassTypeDef,
                    methodParameters.get(0),
                    methodParameters.get(1),
                    methodParameters.get(2),
                    methodParameters.get(3),
                    methodParameters.get(4),
                    recordSerdeShape,
                    argumentFieldNames,
                    serializerFieldNames,
                    chunkFrom,
                    chunkTo
                ))));
        }
        return methods;
    }

    private static String serializeChunkMethodName(int from) {
        return "serializeProperties" + from;
    }

    private StatementDef encodeKeyStatement(ClassTypeDef serializerClassTypeDef,
                                            VariableDef encoder,
                                            int index) {
        return encoder.invoke(
            ENCODE_KEY_KEYS_METHOD,
            serializerClassTypeDef.getStaticField(KEYS_FIELD, KEYS_TYPE),
            ExpressionDef.constant(index)
        );
    }

    @SuppressWarnings("java:S107")
    private StatementDef serializeComponent(VariableDef.This aThis,
                                            ClassTypeDef serializerClassTypeDef,
                                            VariableDef objectEncoder,
                                            VariableDef keyEncoder,
                                            VariableDef.MethodParameter context,
                                            VariableDef.MethodParameter type,
                                            VariableDef.MethodParameter value,
                                            RecordSerdeShape.RecordComponent component,
                                            int index,
                                            Map<String, String> argumentFieldNames,
                                            Map<String, String> serializerFieldNames) {
        ExpressionDef argumentExpression = serializerClassTypeDef.getStaticField(required(argumentFieldNames, component.serializedName()), ARGUMENT_TYPE);
        ClassElement componentType = component.type();
        Method scalarMethod = scalarEncoderMethod(componentType);
        ExpressionDef propertyValue = readComponentValue(value, component);
        StatementDef encodeKey = encodeKeyStatement(serializerClassTypeDef, keyEncoder, index);
        String valueLocalName = RecordSerdeSourceGenUtils.localName(VALUE_LOCAL_PREFIX, index);
        boolean primitive = componentType.isPrimitive() && !componentType.isArray();
        if (scalarMethod != null) {
            // A local keeps the property read to a single access: the inclusion check must not repeat a getter
            StatementDef.DefineAndAssign scalarValueDef = propertyValue.newLocal(valueLocalName);
            if (primitive) {
                StatementDef writePrimitive = StatementDef.multi(
                    encodeKey,
                    encodeScalar(aThis, objectEncoder, scalarMethod, componentType, scalarValueDef.variable())
                );
                return wrapWithPropertyPath(StatementDef.multi(
                    scalarValueDef,
                    SerdeInclusionSourceGen.guard(
                        SerdeInclusionSourceGen.shouldSerializePrimitive(aThis, component.include(), componentType, scalarValueDef.variable()),
                        writePrimitive
                    )
                ), type, argumentExpression);
            }
            StatementDef writeScalar = StatementDef.multi(
                encodeKey,
                scalarValueDef.variable().isNull().ifTrue(
                    objectEncoder.invoke(ENCODE_NULL_METHOD),
                    StatementDef.multi(encodeScalar(aThis, objectEncoder, scalarMethod, componentType, scalarValueDef.variable()))
                )
            );
            return wrapWithPropertyPath(StatementDef.multi(
                scalarValueDef,
                SerdeInclusionSourceGen.guard(
                    SerdeInclusionSourceGen.shouldSerializeScalar(aThis, component.include(), componentType, scalarValueDef.variable()),
                    writeScalar
                )
            ), type, argumentExpression);
        }
        String serializerFieldName = required(serializerFieldNames, component.serializedName());
        ExpressionDef serializer = aThis.field(serializerFieldName, SERIALIZER_TYPE);

        StatementDef.DefineAndAssign propertyValueDef = propertyValue.newLocal(valueLocalName);
        if (primitive) {
            StatementDef writePrimitive = StatementDef.multi(
                encodeKey,
                serializer.invoke(
                    SERIALIZE_METHOD,
                    objectEncoder,
                    context,
                    argumentExpression,
                    propertyValueDef.variable().cast(TypeDef.OBJECT)
                )
            );
            return wrapWithPropertyPath(StatementDef.multi(
                propertyValueDef,
                SerdeInclusionSourceGen.guard(
                    SerdeInclusionSourceGen.shouldSerializePrimitive(aThis, component.include(), componentType, propertyValueDef.variable()),
                    writePrimitive
                )
            ), type, argumentExpression);
        }
        StatementDef writeValue = StatementDef.multi(
            encodeKey,
            propertyValueDef.variable().isNull().ifTrue(
                objectEncoder.invoke(ENCODE_NULL_METHOD),
                StatementDef.multi(
                    serializer.invoke(
                        SERIALIZE_METHOD,
                        objectEncoder,
                        context,
                        argumentExpression,
                        propertyValueDef.variable().cast(TypeDef.OBJECT)
                    )
                )
            )
        );
        return wrapWithPropertyPath(StatementDef.multi(
            propertyValueDef,
            SerdeInclusionSourceGen.guard(
                SerdeInclusionSourceGen.shouldSerializeValue(aThis, component.include(), context, serializer, propertyValueDef.variable()),
                writeValue
            )
        ), type, argumentExpression);
    }

    private StatementDef encodeScalar(VariableDef.This aThis,
                                      VariableDef encoder,
                                      Method scalarMethod,
                                      ClassElement type,
                                      ExpressionDef value) {
        if (SerdeWholeFloatsSourceGen.isFloatingPoint(type)) {
            return SerdeWholeFloatsSourceGen.encode(wholeFloats, aThis, encoder, scalarMethod, type, value);
        }
        return encoder.invoke(scalarMethod, value);
    }

    private String indexedName(String prefix, int index) {
        return prefix + "_" + index;
    }

    private ExpressionDef keysCreateExpression(ClassTypeDef serializerClassTypeDef,
                                               List<RecordSerdeShape.RecordComponent> components,
                                               List<String> keyFieldNames) {
        List<ExpressionDef> keyExpressions = keyFieldNames.stream()
            .map(keyFieldName -> (ExpressionDef) serializerClassTypeDef.getStaticField(keyFieldName, STRING_TYPE))
            .toList();
        if (components.stream().noneMatch(component -> !component.keyMetadata().isEmpty())) {
            return KEYS_TYPE.invokeStatic(
                KEYS_CREATE_METHOD,
                STRING_TYPE.array().instantiate(keyExpressions)
            );
        }
        List<ExpressionDef> descriptorExpressions = new ArrayList<>(components.size());
        for (int i = 0; i < components.size(); i++) {
            List<ExpressionDef> metadataExpressions = components.get(i).keyMetadata().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .flatMap(entry -> Stream.<ExpressionDef>of(
                    RecordSerdeSourceGenUtils.keyMetadataPropertyExpression(entry.getKey()),
                    ExpressionDef.constant(entry.getValue())
                ))
                .toList();
            descriptorExpressions.add(metadataExpressions.isEmpty()
                ? KEY_DESCRIPTOR_TYPE.instantiate(keyExpressions.get(i))
                : KEY_DESCRIPTOR_TYPE.invokeStatic(
                    KEY_DESCRIPTOR_CREATE_METHOD,
                    keyExpressions.get(i),
                    STRING_TYPE.array().instantiate(metadataExpressions)
                ));
        }
        return KEYS_TYPE.invokeStatic(
            KEYS_CREATE_WITH_METADATA_METHOD,
            KEY_DESCRIPTOR_TYPE.array().instantiate(descriptorExpressions)
        );
    }

    private static boolean isXmlAttribute(RecordSerdeShape.RecordComponent component) {
        return Boolean.parseBoolean(component.keyMetadata().get(SerdeConfig.XML_ATTRIBUTE_PROPERTY));
    }

    private static String required(Map<String, String> names, String key) {
        return Objects.requireNonNull(names.get(key));
    }

    private ExpressionDef readComponentValue(VariableDef.MethodParameter value,
                                            RecordSerdeShape.RecordComponent component) {
        PropertyElement propertyElement = component.propertyElement();
        if (propertyElement == null) {
            return invokeReadMethod(value, Objects.requireNonNull(component.getterMethod()));
        }
        MethodElement readMethod = propertyElement.getReadMethod().orElse(null);
        if (readMethod != null && SerdeSourceGenNames.requiresSourceWriterEscape(readMethod.getName())) {
            return invokeReadMethod(value, readMethod);
        }
        return value.getPropertyValue(propertyElement);
    }

    private ExpressionDef invokeReadMethod(VariableDef.MethodParameter value, MethodElement readMethod) {
        if (SerdeSourceGenNames.requiresSourceWriterEscape(readMethod.getName())) {
            return value.invoke(
                SerdeSourceGenNames.escapeSourceWriterFormat(readMethod.getName()),
                TypeDef.of(readMethod.getReturnType())
            );
        }
        return value.invoke(readMethod);
    }

    private @Nullable Method scalarEncoderMethod(ClassElement type) {
        return switch (type.getName()) {
            case "boolean", "java.lang.Boolean" -> type.isArray() ? null : ENCODE_BOOLEAN_METHOD;
            case "byte", "java.lang.Byte" -> type.isArray() ? null : ENCODE_BYTE_METHOD;
            case "short", "java.lang.Short" -> type.isArray() ? null : ENCODE_SHORT_METHOD;
            case "char", "java.lang.Character" -> type.isArray() ? null : ENCODE_CHAR_METHOD;
            case "int", "java.lang.Integer" -> type.isArray() ? null : ENCODE_INT_METHOD;
            case "long", "java.lang.Long" -> type.isArray() ? null : ENCODE_LONG_METHOD;
            case "float", "java.lang.Float" -> type.isArray() ? null : ENCODE_FLOAT_METHOD;
            case "double", "java.lang.Double" -> type.isArray() ? null : ENCODE_DOUBLE_METHOD;
            case "java.lang.String" -> type.isArray() ? null : ENCODE_STRING_METHOD;
            case "java.math.BigInteger" -> type.isArray() ? null : ENCODE_BIG_INTEGER_METHOD;
            case "java.math.BigDecimal" -> type.isArray() ? null : ENCODE_BIG_DECIMAL_METHOD;
            default -> null;
        };
    }

    private boolean isSelfReferentialComponent(ClassElement element,
                                               RecordSerdeShape recordSerdeShape,
                                               String componentName) {
        for (RecordSerdeShape.RecordComponent component : recordSerdeShape.components()) {
            if (component.serializedName().equals(componentName) && SerdeSourceGenRecursion.isDirectlyRecursive(element, component.type())) {
                return true;
            }
        }
        return false;
    }

    private boolean isIndirectlyRecursiveComponent(SerdeSourceGenRecursion recursion,
                                                   RecordSerdeShape recordSerdeShape,
                                                   String componentName) {
        for (RecordSerdeShape.RecordComponent component : recordSerdeShape.components()) {
            if (component.serializedName().equals(componentName) && recursion.isIndirectlyRecursive(component.type())) {
                return true;
            }
        }
        return false;
    }

    private StatementDef wrapWithPropertyPath(StatementDef statement,
                                              VariableDef.MethodParameter type,
                                              ExpressionDef argumentExpression) {
        return StatementDef.doTry(statement)
            .doCatch(ClassTypeDef.of(Throwable.class), exceptionVariable ->
                ClassTypeDef.of(GeneratedSerdeExceptionUtil.class)
                    .invokeStatic(
                        WITH_PROPERTY_PATH_THROWABLE_METHOD,
                        exceptionVariable,
                        type,
                        argumentExpression
                    )
                    .doThrow()
            );
    }

    private ParameterDef parameter(String name, TypeDef type) {
        return ParameterDef.builder(name, type)
            .addAnnotation(Parameter.class)
            .build();
    }
}
