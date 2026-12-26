/*
 * Copyright 2017-2021 original authors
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
package io.micronaut.serde.support;

import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.BeanResolutionContext;
import io.micronaut.context.DefaultBeanResolutionContext;
import io.micronaut.context.Qualifier;
import io.micronaut.context.annotation.BootstrapContextCompatible;
import io.micronaut.context.annotation.DependsOn;
import io.micronaut.context.annotation.Secondary;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.context.exceptions.BeanContextException;
import io.micronaut.context.exceptions.ConfigurationException;
import io.micronaut.context.exceptions.DisabledBeanException;
import io.micronaut.context.exceptions.NoSuchBeanException;
import io.micronaut.context.exceptions.NonUniqueBeanException;
import io.micronaut.core.annotation.AnnotationMetadata;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Order;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.order.OrderUtil;
import io.micronaut.core.type.Argument;
import io.micronaut.core.util.CollectionUtils;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.ParametrizedInstantiatableBeanDefinition;
import io.micronaut.inject.ValidatedBeanDefinition;
import io.micronaut.inject.annotation.MutableAnnotationMetadata;
import io.micronaut.inject.qualifiers.AnyQualifier;
import io.micronaut.inject.qualifiers.MatchArgumentQualifier;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.FormatConfiguration;
import io.micronaut.serde.FormattedDeserializer;
import io.micronaut.serde.FormattedSerializer;
import io.micronaut.serde.Serde;
import io.micronaut.serde.SerdeIntrospections;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.config.naming.PropertyNamingStrategy;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.support.deserializers.ObjectDeserializer;
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback;
import io.micronaut.serde.support.deserializers.collect.CoreCollectionsDeserializers;
import io.micronaut.serde.support.serdes.ObjectArraySerde;
import io.micronaut.serde.support.serdes.Serdes;
import io.micronaut.serde.support.serializers.CoreSerializers;
import io.micronaut.serde.support.serializers.ObjectSerializer;
import io.micronaut.serde.support.util.ContextBoundSerdes;
import io.micronaut.serde.support.util.TypeKey;
import io.micronaut.serde.util.BuiltInScalarSerializer;
import io.micronaut.serde.util.CustomizableDeserializer;
import io.micronaut.serde.util.CustomizableSerializer;
import io.micronaut.serde.util.DocumentContextTracker;
import io.micronaut.serde.util.GeneratedSerde;
import io.micronaut.serde.util.GeneratedSerdeWholeFloatsUtil;
import io.micronaut.serde.util.UserSerdes;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Default implementation of the {@link io.micronaut.serde.SerdeRegistry} interface.
 */
@Singleton
@BootstrapContextCompatible
public class DefaultSerdeRegistry implements SerdeRegistry {

    private final List<BeanDefinition<Serializer>> serializers = new ArrayList<>(100);
    private final List<BeanDefinition<Deserializer>> deserializers = new ArrayList<>(100);
    /**
     * A pre-instantiate callback observes every object instantiation; only the runtime object
     * deserializers invoke it, so generated deserializers stand down while one is registered.
     */
    private final boolean preInstantiateCallbackPresent;
    /**
     * The definition of the callback given to the runtime object deserializers, kept only for the development
     * mode check of {@link #isBuiltFromCurrentDefinitions()}.
     */
    private final @Nullable BeanDefinition<SerdeDeserializationPreInstantiateCallback> preInstantiateCallbackDefinition;
    private final List<BeanDefinition<Serde>> internalSerdes = new ArrayList<>(100);

    // if there is a single Serde that is part of the serializerMap *and* deserializerMap, this can
    // lead to interface type check thrashing. For that reason, we wrap the serializer side with
    // a wrapper object.
    private final Map<TypeKey, SerializerWrapper> serializerMap = new ConcurrentHashMap<>(50);
    private final Map<TypeKey, Deserializer<?>> deserializerMap = new ConcurrentHashMap<>(50);

    private final BeanContext beanContext;
    private final SerdeIntrospections introspections;
    private final ObjectSerializer objectSerializer;
    private final ObjectDeserializer objectDeserializer;
    private final Serde<Object[]> objectArraySerde;
    private final ConversionService conversionService;
    private final SerdeConfiguration serdeConfiguration;
    private final SerializationConfiguration serializationConfiguration;
    private final DeserializationConfiguration deserializationConfiguration;
    // The contexts of every document share these: the configuration of a registry does not change
    private final Optional<SerdeConfiguration> optionalSerdeConfiguration;
    private final Optional<SerializationConfiguration> optionalSerializationConfiguration;
    private final Optional<DeserializationConfiguration> optionalDeserializationConfiguration;
    private final Set<SerializationConfiguration.Feature> serializationFeatures;
    private final Set<DeserializationConfiguration.Feature> deserializationFeatures;
    // The scalar types whose serializers the generated serializers asked for, in the low half, and those of them
    // with a built-in serializer, in the high half. See hasBuiltInScalarSerializers.
    private volatile long scalarSerializers;

    /**
     * Default constructor.
     *
     * @param beanContext                  The bean context
     * @param introspections               The introspections
     * @param conversionService            The conversion service
     * @param serdeConfiguration           The {@link SerdeConfiguration}
     * @param serializationConfiguration   The {@link SerializationConfiguration}
     * @param deserializationConfiguration The {@link DeserializationConfiguration}
     */
    public DefaultSerdeRegistry(
        BeanContext beanContext,
        SerdeIntrospections introspections,
        ConversionService conversionService,
        SerdeConfiguration serdeConfiguration,
        SerializationConfiguration serializationConfiguration,
        DeserializationConfiguration deserializationConfiguration) {
        this.serdeConfiguration = serdeConfiguration;
        this.serializationConfiguration = serializationConfiguration;
        this.deserializationConfiguration = deserializationConfiguration;
        this.optionalSerdeConfiguration = Optional.of(serdeConfiguration);
        this.optionalSerializationConfiguration = Optional.of(serializationConfiguration);
        this.optionalDeserializationConfiguration = Optional.of(deserializationConfiguration);
        this.serializationFeatures = SerializationConfiguration.features(serializationConfiguration);
        this.deserializationFeatures = deserializationConfiguration.features();
        this.introspections = introspections;
        this.beanContext = beanContext;
        this.conversionService = conversionService;

        registerSerializersDeserializersFromBeanContext(beanContext);
        registerBuiltInSerdes();

        this.objectSerializer = new ObjectSerializer(
            introspections,
            serdeConfiguration,
            serializationConfiguration,
            beanContext);
        BeanRegistration<SerdeDeserializationPreInstantiateCallback> callbackRegistration = preInstantiateCallbackRegistration(beanContext);
        SerdeDeserializationPreInstantiateCallback preInstantiateCallback = callbackRegistration == null ? null : callbackRegistration.getBean();
        this.preInstantiateCallbackDefinition = callbackRegistration == null ? null : callbackRegistration.getBeanDefinition();
        this.preInstantiateCallbackPresent = preInstantiateCallback != null;
        this.objectDeserializer = new ObjectDeserializer(introspections,
            deserializationConfiguration,
            serdeConfiguration,
            preInstantiateCallback
        );
        this.objectArraySerde = new ObjectArraySerde();
    }

    private void registerSerializersDeserializersFromBeanContext(@Nullable BeanContext beanContext) {
        if (beanContext == null) {
            return;
        }
        addContextDefinitions(beanContext, Serializer.class, serializers);
        addContextDefinitions(beanContext, Deserializer.class, deserializers);
    }

    private static <S> void addContextDefinitions(BeanContext beanContext, Class<S> serdeType, List<BeanDefinition<S>> target) {
        for (BeanDefinition<S> definition : beanContext.getBeanDefinitions(serdeType)) {
            if (definition.getDeclaringType().orElse(null) == LegacyBeansFactory.class) {
                continue;
            }
            final List<Argument<?>> typeArguments = definition.getTypeArguments(serdeType);
            if (CollectionUtils.isEmpty(typeArguments)) {
                throw new ConfigurationException(serdeType.getSimpleName() + " without generic types defined: " + definition.getBeanType());
            }
            final Argument<?> argument = typeArguments.iterator().next();
            if (!argument.equalsType(Argument.OBJECT_ARGUMENT)) {
                target.add(definition);
            }
        }
    }

    /**
     * Whether the serializer, deserializer and pre-instantiate callback definitions of the context are still those
     * this registry was built from. Development mode asks once, after it starts watching the definitions, so that a
     * registry created before then, which a definition registered in between would have missed, is rebuilt. Nothing
     * else calls it, and nothing is kept for it: it reads the definitions again.
     *
     * @return Whether the registry is built from the current definitions
     */
    boolean isBuiltFromCurrentDefinitions() {
        List<BeanDefinition<Serializer>> currentSerializers = new ArrayList<>();
        List<BeanDefinition<Deserializer>> currentDeserializers = new ArrayList<>();
        addContextDefinitions(beanContext, Serializer.class, currentSerializers);
        addContextDefinitions(beanContext, Deserializer.class, currentDeserializers);
        return holdsExactly(serializers, currentSerializers)
            && holdsExactly(deserializers, currentDeserializers)
            && holdsCurrentPreInstantiateCallback();
    }

    private boolean holdsCurrentPreInstantiateCallback() {
        if (preInstantiateCallbackDefinition != null) {
            // the definition the context selects now, compared without creating a callback, which a prototype would
            // create again only to be discarded
            return preInstantiateCallbackDefinition.equals(selectedPreInstantiateCallbackDefinition(beanContext));
        }
        // no callback held: one that the context now selects is current only if it creates none, as a factory that
        // disables its callback does
        return preInstantiateCallbackRegistration(beanContext) == null;
    }

    private static @Nullable BeanDefinition<SerdeDeserializationPreInstantiateCallback> selectedPreInstantiateCallbackDefinition(BeanContext beanContext) {
        try {
            return beanContext.findBeanDefinition(SerdeDeserializationPreInstantiateCallback.class).orElse(null);
        } catch (NonUniqueBeanException _) {
            // no single one, which the registry, built from one, does not hold
            return null;
        }
    }

    /**
     * The callback the context resolves, with the definition it resolved it from, both from the one resolution, so that
     * a callback registered in between cannot pair one callback with the definition of another. Like an optional
     * lookup of the callback, it leaves none when there is none or when its factory disables it.
     *
     * @param beanContext The bean context
     * @return The registration of the callback, or {@code null} if there is none
     */
    private static @Nullable BeanRegistration<SerdeDeserializationPreInstantiateCallback> preInstantiateCallbackRegistration(BeanContext beanContext) {
        try {
            BeanRegistration<SerdeDeserializationPreInstantiateCallback> registration =
                beanContext.getBeanRegistration(SerdeDeserializationPreInstantiateCallback.class, null);
            // a nullable definition leaves a registration without a bean, which getBean does not declare, and an optional
            // lookup leaves no callback for it
            return registration.getBean() == null ? null : registration; // NOSONAR java:S2583
        } catch (NonUniqueBeanException e) {
            // a subtype of NoSuchBeanException: two callbacks of equal precedence fail the lookup, as an optional one does
            throw e;
        } catch (NoSuchBeanException | DisabledBeanException _) {
            return null;
        }
    }

    private static <S> boolean holdsExactly(List<BeanDefinition<S>> held, List<BeanDefinition<S>> current) {
        int fromContext = 0;
        for (BeanDefinition<S> definition : held) {
            if (!(definition instanceof InternalSerdeBeanDefinition<?>)) {
                fromContext++;
            }
        }
        return fromContext == current.size() && held.containsAll(current);
    }

    @Override
    public SerdeRegistry cloneWithConfiguration(@Nullable SerdeConfiguration configuration, @Nullable SerializationConfiguration serializationConfiguration, @Nullable DeserializationConfiguration deserializationConfiguration) {
        return cloneWithConfiguration(configuration, serializationConfiguration, deserializationConfiguration, introspections);
    }

    @Override
    public SerdeRegistry cloneWithConfiguration(@Nullable SerdeConfiguration configuration,
                                                @Nullable SerializationConfiguration serializationConfiguration,
                                                @Nullable DeserializationConfiguration deserializationConfiguration,
                                                SerdeIntrospections introspections) {
        return new DefaultSerdeRegistry(
            beanContext,
            introspections,
            conversionService,
            configuration == null ? this.serdeConfiguration : configuration,
            serializationConfiguration == null ? this.serializationConfiguration : serializationConfiguration,
            deserializationConfiguration == null ? this.deserializationConfiguration : deserializationConfiguration
        );
    }

    /**
     * Find internal serde by type.
     *
     * @param type The serde type
     * @param <T>  The serde type
     * @return a serde or null
     */
    @Nullable
    @Internal
    public <T> Serde<T> findInternalSerde(Argument<T> type) {
        for (BeanDefinition<Serde> serdeBeanDefinition : internalSerdes) {
            if (serdeBeanDefinition instanceof InternalSerdeBeanDefinition<?> internalSerdeBeanDefinition
                && internalSerdeBeanDefinition.typeArgument.isAssignableFrom(type)) {
                return (Serde<T>) internalSerdeBeanDefinition.value;
            }
        }
        return null;
    }

    private void registerBuiltInSerdes() {
        Serdes.register(serdeConfiguration, introspections, serdeRegistrar -> {
            try {
                for (Argument<?> type : serdeRegistrar.getTypes()) {
                    deserializers.add(new InternalSerdeBeanDefinition<>(type, Deserializer.class, serdeRegistrar, serdeRegistrar.getOrder()));
                    serializers.add(new InternalSerdeBeanDefinition<>(type, Serializer.class, serdeRegistrar, serdeRegistrar.getOrder()));
                    internalSerdes.add(new InternalSerdeBeanDefinition<>(type, Serde.class, serdeRegistrar, serdeRegistrar.getOrder()));
                }
            } catch (NoClassDefFoundError ignore) {
                // Might be a missing sql module
            }
        });
        CoreCollectionsDeserializers.register(conversionService, deserializerRegistrar -> {
            for (Argument<?> type : deserializerRegistrar.getTypes()) {
                deserializers.add(new InternalSerdeBeanDefinition<>(type, Deserializer.class, deserializerRegistrar, deserializerRegistrar.getOrder()));
            }
        });
        CoreSerializers.register(serializationConfiguration, serializerRegistrar -> {
            for (Argument<?> type : serializerRegistrar.getTypes()) {
                serializers.add(new InternalSerdeBeanDefinition<>(type, Serializer.class, serializerRegistrar, serializerRegistrar.getOrder()));
            }
        });
    }

    @Override
    public <T, D extends Serializer<? extends T>> D findCustomSerializer(Class<? extends D> serializerClass) throws SerdeException {
        checkBeanContext();
        D serializer = beanContext().findBean(serializerClass).orElseThrow(() -> new SerdeException("Cannot find serializer: " + serializerClass));
        beanContext().findBeanDefinition(serializerClass).ifPresent(definition -> markUserSerde(definition, serializer));
        return serializer;
    }

    @Override
    public <T, D extends Deserializer<? extends T>> D findCustomDeserializer(Class<? extends D> deserializerClass) throws SerdeException {
        checkBeanContext();
        D deserializer = beanContext().findBean(deserializerClass).orElseThrow(() -> new SerdeException("Cannot find deserializer: " + deserializerClass));
        beanContext().findBeanDefinition(deserializerClass).ifPresent(definition -> markUserSerde(definition, deserializer));
        return deserializer;
    }

    @Override
    public <D extends PropertyNamingStrategy> D findNamingStrategy(Class<? extends D> namingStrategyClass) throws SerdeException {
        checkBeanContext();
        return beanContext().findBean(namingStrategyClass).orElseThrow(() -> new SerdeException("Cannot find naming strategy: " + namingStrategyClass));
    }

    private void checkBeanContext() throws SerdeException {
        if (beanContext == null) {
            throw new SerdeException("No bean context present!");
        }
    }

    private BeanContext beanContext() {
        return Objects.requireNonNull(beanContext);
    }

    @Override
    public <T> Deserializer<? extends T> findDeserializer(Argument<? extends T> type) throws SerdeException {
        Objects.requireNonNull(type, "Type cannot be null");
        final TypeKey key = new TypeKey(type);
        final Deserializer<?> deserializer = deserializerMap.get(key);
        if (deserializer != null) {
            return (Deserializer<? extends T>) deserializer;
        }
        if (type.getType().equals(Object.class)) {
            return (Deserializer<? extends T>) objectDeserializer;
        }
        if (type.getType().equals(Object[].class)) {
            return (Deserializer<? extends T>) objectArraySerde;
        }

        Collection<BeanDefinition<Deserializer>> beanDefinitions = MatchArgumentQualifier.covariant(Deserializer.class, type)
            .filter(Deserializer.class, deserializers);
        beanDefinitions = withoutSpecificSerdesForOtherTypes(beanDefinitions, Deserializer.class, type, this::createSpecificDeserializerConstructor);
        beanDefinitions = withoutSpecificSerdesReplacedForType(beanDefinitions, Deserializer.class, type, this::createSpecificDeserializerConstructor);
        if (preInstantiateCallbackPresent) {
            beanDefinitions = beanDefinitions.stream().filter(candidate -> !createSpecificDeserializerConstructor(candidate)).toList();
        }
        BeanDefinition<Deserializer> deserBeanDefinition;
        if (beanDefinitions.size() == 1) {
            deserBeanDefinition = beanDefinitions.iterator().next();
        } else if (!beanDefinitions.isEmpty()) {
            deserBeanDefinition = lastChanceResolveDeserializer(type, beanDefinitions);
        } else {
            deserBeanDefinition = null;
        }
        if (deserBeanDefinition != null) {
            Deserializer<?> deser;
            if (deserBeanDefinition instanceof InternalSerdeBeanDefinition<?> internalSerdeBeanDefinition) {
                deser = (Deserializer<?>) internalSerdeBeanDefinition.value;
            } else if (createSpecificDeserializerConstructor(deserBeanDefinition)) {
                deser = new SpecificBeanDeserializer(specificBeanFactory(deserBeanDefinition));
            } else {
                deser = beanContext.getBean(deserBeanDefinition);
                markUserSerde(deserBeanDefinition, deser);
            }
            deserializerMap.put(key, deser);
            return (Deserializer<? extends T>) deser;
        }
        if (key.getType().isArray()) {
            deserializerMap.put(key, objectArraySerde);
            return (Deserializer<? extends T>) objectArraySerde;
        }
        deserializerMap.put(key, objectDeserializer);
        return (Deserializer<? extends T>) objectDeserializer;
    }

    @Override
    public <T> Collection<BeanIntrospection<? extends T>> getDeserializableSubtypes(Class<T> superType) {
        return introspections.findSubtypeDeserializables(superType);
    }

    @Override
    public <T> Serializer<? super T> findSerializer(Argument<? extends T> type) throws SerdeException {
        Objects.requireNonNull(type, "Type cannot be null");
        final TypeKey key = new TypeKey(type);
        SerializerWrapper wrapper = serializerMap.get(key);
        if (wrapper != null) {
            return (Serializer<? super T>) wrapper.serializer;
        }
        if (type.getType().equals(Object.class)) {
            return objectSerializer;
        }
        if (type.getType().equals(Object[].class)) {
            return (Serializer<? super T>) objectArraySerde;
        }

        BeanDefinition<Serializer> serializerBeanDefinition = selectSerializer(type);
        if (serializerBeanDefinition != null) {
            Serializer<?> ser;
            if (serializerBeanDefinition instanceof InternalSerdeBeanDefinition<?> internalSerdeBeanDefinition) {
                ser = (Serializer<?>) internalSerdeBeanDefinition.value;
            } else if (createSpecificSerializerConstructor(serializerBeanDefinition)) {
                ser = new SpecificBeanSerializer(specificBeanFactory(serializerBeanDefinition));
            } else {
                ser = beanContext.getBean(serializerBeanDefinition);
                markUserSerde(serializerBeanDefinition, ser);
            }
            serializerMap.put(key, new SerializerWrapper(ser));
            return (Serializer<? super T>) ser;
        }
        if (key.getType().isArray()) {
            serializerMap.put(key, new SerializerWrapper(objectArraySerde));
            return (Serializer<? super T>) objectArraySerde;
        }
        serializerMap.put(key, new SerializerWrapper(objectSerializer));
        return objectSerializer;
    }

    /**
     * The bean definition of the serializer that is selected for a type, which is not created here.
     *
     * @param type The type
     * @return The bean definition, or {@code null} for a type that the object or the array serializer writes
     * @throws SerdeException If several serializers are registered for the type and none comes first
     */
    @Nullable
    private BeanDefinition<Serializer> selectSerializer(Argument<?> type) throws SerdeException {
        Collection<BeanDefinition<Serializer>> beanDefinitions = MatchArgumentQualifier.contravariant(Serializer.class, type)
            .filter(Serializer.class, serializers);
        beanDefinitions = withoutSpecificSerdesForOtherTypes(beanDefinitions, Serializer.class, type, this::createSpecificSerializerConstructor);
        beanDefinitions = withoutSpecificSerdesReplacedForType(beanDefinitions, Serializer.class, type, this::createSpecificSerializerConstructor);
        if (beanDefinitions.size() == 1) {
            return beanDefinitions.iterator().next();
        }
        if (!beanDefinitions.isEmpty()) {
            return lastChanceResolveSerializer(type, beanDefinitions);
        }
        return null;
    }

    /**
     * Whether the serializers selected for scalar types are the built-in ones, for a generated serializer, which
     * asks each time it is specialized. The serializer selected for a type does not change, so each scalar type is
     * resolved once. The lookup is not made through a context: it tells which serializer is selected and keeps
     * none, so it does not bind the serializers of a document to it.
     *
     * @param scalars The scalar types, as {@link GeneratedSerdeWholeFloatsUtil#builtInSerializers} takes them
     * @return Whether the serializers of all of them are built in
     */
    final boolean hasBuiltInScalarSerializers(int scalars) {
        long state = scalarSerializers;
        int unresolved = scalars & ~(int) state;
        if (unresolved != 0) {
            int builtIn = GeneratedSerdeWholeFloatsUtil.builtInSerializers(unresolved, this::selectsBuiltInScalarSerializer);
            // Two threads that resolve different types can lose one of the updates, which is resolved again by a
            // later call. What this call read first is kept, so it answers for every type it found resolved.
            state |= scalarSerializers | Integer.toUnsignedLong(unresolved) | (long) builtIn << Integer.SIZE;
            scalarSerializers = state;
        }
        return ((int) (state >>> Integer.SIZE) & scalars) == scalars;
    }

    /**
     * Whether the serializer selected for a scalar type is a built-in one. The bean definition that is selected
     * tells: a serializer of the application is not created to answer, so one that cannot be created does not
     * stop a bean that has no property of its type from being written. A type with several serializers of which
     * none comes first counts as one with a serializer of the application: the runtime serializer, which then
     * writes the bean, reports them for a bean with a property of the type.
     *
     * <p>A registry that extends this one has no built-in serializer of a scalar type for the generated
     * serializers, see {@link #selectsSerializersByTypeAlone()}.</p>
     *
     * @param type The scalar type
     * @return Whether the serializer selected for it is built in
     */
    // Not private: a test counts the calls
    boolean selectsBuiltInScalarSerializer(Argument<?> type) {
        if (!selectsSerializersByTypeAlone()) {
            return false;
        }
        try {
            return selectSerializer(type) instanceof InternalSerdeBeanDefinition<?> internal
                && internal.value instanceof BuiltInScalarSerializer;
        } catch (SerdeException | BeanContextException _) {
            return false;
        }
    }

    /**
     * Whether the serializer of a property depends on the type of the property alone, which is what lets a
     * generated serializer ask once for a scalar type and then write every property of the type itself. This
     * registry selects by the type. A registry that extends it can answer another serializer from
     * {@link #findSerializer(Argument)}, and the runtime serializer asks it with the argument of the property,
     * so it can answer by the name or by the annotations of one property. Asking it for the type would not
     * tell: a bean with a property of a scalar type is left to the runtime serializer.
     *
     * @return Whether this registry is the default one
     */
    // Not private: a test that counts the lookups extends the registry
    boolean selectsSerializersByTypeAlone() {
        return getClass() == DefaultSerdeRegistry.class;
    }

    /**
     * A serde created per type from the context and the argument, such as a generated serde, is
     * written for exactly the type it declares. It must not be picked for a supertype or a subtype
     * of that type through variance: a generated subtype deserializer cannot resolve the
     * discriminator of its supertype, and a generated supertype serializer would drop the properties
     * of a subtype. Those lookups keep resolving to the runtime object serdes.
     */
    private static <S> Collection<BeanDefinition<S>> withoutSpecificSerdesForOtherTypes(Collection<BeanDefinition<S>> candidates,
                                                                                        Class<S> serdeType,
                                                                                        Argument<?> type,
                                                                                        Predicate<BeanDefinition<S>> specific) {
        boolean anyExcluded = false;
        for (BeanDefinition<S> candidate : candidates) {
            if (isSpecificForOtherType(candidate, serdeType, type, specific)) {
                anyExcluded = true;
                break;
            }
        }
        if (!anyExcluded) {
            return candidates;
        }
        List<BeanDefinition<S>> filtered = new ArrayList<>(candidates.size());
        for (BeanDefinition<S> candidate : candidates) {
            if (!isSpecificForOtherType(candidate, serdeType, type, specific)) {
                filtered.add(candidate);
            }
        }
        return filtered;
    }

    /**
     * A serde bean declared for exactly the looked up type, such as a hand-written serializer or
     * deserializer, replaces the serde created per type from the context and the argument, such as a
     * generated serde, for that type. The generated serde stands in for the runtime object serde, which
     * a declared serde bean always took precedence over.
     */
    private static <S> Collection<BeanDefinition<S>> withoutSpecificSerdesReplacedForType(Collection<BeanDefinition<S>> candidates,
                                                                                          Class<S> serdeType,
                                                                                          Argument<?> type,
                                                                                          Predicate<BeanDefinition<S>> specific) {
        if (candidates.size() < 2) {
            return candidates;
        }
        boolean anySpecific = false;
        boolean anyReplacement = false;
        for (BeanDefinition<S> candidate : candidates) {
            if (specific.test(candidate)) {
                anySpecific = true;
            } else if (declaresExactType(candidate, serdeType, type)) {
                anyReplacement = true;
            }
        }
        if (!anySpecific || !anyReplacement) {
            return candidates;
        }
        return candidates.stream().filter(specific.negate()).toList();
    }

    private static <S> boolean isSpecificForOtherType(BeanDefinition<S> candidate,
                                                      Class<S> serdeType,
                                                      Argument<?> type,
                                                      Predicate<BeanDefinition<S>> specific) {
        return specific.test(candidate) && !declaresExactType(candidate, serdeType, type);
    }

    private static <S> boolean declaresExactType(BeanDefinition<S> candidate, Class<S> serdeType, Argument<?> type) {
        List<Argument<?>> typeArguments = candidate.getTypeArguments(serdeType);
        return !typeArguments.isEmpty() && typeArguments.get(0).getType().equals(type.getType());
    }

    private boolean createSpecificSerializerConstructor(BeanDefinition<Serializer> serializerBeanDefinition) {
        return hasRuntimeConstructorArguments(serializerBeanDefinition, Serializer.EncoderContext.class);
    }

    private boolean createSpecificDeserializerConstructor(BeanDefinition<Deserializer> deserBeanDefinition) {
        return hasRuntimeConstructorArguments(deserBeanDefinition, Deserializer.DecoderContext.class);
    }

    /**
     * The factory of a serde bean created with the context and the type, from the definition the registry has already
     * selected.
     */
    private <T> SpecificBeanFactory<T> specificBeanFactory(BeanDefinition<T> beanDefinition) {
        ParametrizedInstantiatableBeanDefinition<T> parametrizedBeanDefinition = (ParametrizedInstantiatableBeanDefinition<T>) beanDefinition;
        Argument<Object>[] arguments = parametrizedBeanDefinition.getRequiredArguments();
        // The bean context also resolves the beans a definition depends on, the interceptors of a proxy and the
        // created bean listeners: such a bean keeps being created by it
        boolean createdByDefinition = !beanDefinition.isProxy()
            && !beanDefinition.hasAnnotation(DependsOn.class)
            && !hasBeanCreatedEventListener(beanDefinition.getBeanType());
        // A generated serde passes the context of each document on; a user serde may keep the one it is created with.
        // The generated serdes are declared @Internal (the javax Generated annotation is not kept at runtime)
        boolean contextBound = !beanDefinition.hasDeclaredAnnotation(Internal.class);
        return new SpecificBeanFactory<>(beanContext, parametrizedBeanDefinition, arguments[0].getName(), arguments[1].getName(), createdByDefinition, contextBound);
    }

    private boolean hasBeanCreatedEventListener(Class<?> beanType) {
        for (BeanDefinition<BeanCreatedEventListener> listener : beanContext.getBeanDefinitions(BeanCreatedEventListener.class)) {
            List<Argument<?>> typeArguments = listener.getTypeArguments(BeanCreatedEventListener.class);
            if (typeArguments.isEmpty() || typeArguments.get(0).getType().isAssignableFrom(beanType)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasRuntimeConstructorArguments(BeanDefinition<?> beanDefinition, Class<?> contextType) {
        if (!(beanDefinition instanceof ParametrizedInstantiatableBeanDefinition<?> parametrizedBeanDefinition)) {
            return false;
        }
        Argument<?>[] arguments = parametrizedBeanDefinition.getRequiredArguments();
        return arguments.length == 2
            && arguments[0].getType().equals(contextType)
            && arguments[1].getType().equals(Argument.class);
    }

    private <T> BeanDefinition<T> lastChanceResolve(Argument<?> type,
                                                    Collection<BeanDefinition<T>> candidates,
                                                    String beansResolved) throws SerdeException {
        if (candidates.size() > 1) {
            List<BeanDefinition<T>> primary = candidates.stream().filter(BeanDefinition::isPrimary).toList();
            if (!primary.isEmpty()) {
                candidates = primary;
            }
        }
        if (candidates.size() == 1) {
            return candidates.iterator().next();
        }
        candidates = candidates.stream().filter(candidate -> !candidate.hasDeclaredStereotype(Secondary.class)).toList();
        if (candidates.size() == 1) {
            return candidates.iterator().next();
        }
        // pick the bean with the highest priority
        final Iterator<BeanDefinition<T>> i = candidates.stream()
            .sorted((bean1, bean2) -> {
                int order1 = OrderUtil.getOrder(bean1.getAnnotationMetadata());
                int order2 = OrderUtil.getOrder(bean2.getAnnotationMetadata());
                return Integer.compare(order1, order2);
            })
            .iterator();
        if (i.hasNext()) {
            final BeanDefinition<T> bean = i.next();
            if (i.hasNext()) {
                // check there are not 2 beans with the same order
                final BeanDefinition<T> next = i.next();
                if (OrderUtil.getOrder(bean.getAnnotationMetadata()) == OrderUtil.getOrder(next.getAnnotationMetadata())) {
                    throw new SerdeException("Multiple possible " + beansResolved + " found for type [" + type + "]: " + candidates);
                }
            }
            return bean;
        }
        throw new SerdeException("Multiple possible " + beansResolved + " found for type [" + type + "]: " + candidates);
    }

    private BeanDefinition<Serializer> lastChanceResolveSerializer(
        Argument<?> type,
        Collection<BeanDefinition<Serializer>> candidates) throws SerdeException {

        return lastChanceResolve(type, candidates, "serializers");
    }

    private BeanDefinition<Deserializer> lastChanceResolveDeserializer(
        Argument<?> type,
        Collection<BeanDefinition<Deserializer>> candidates) throws SerdeException {

        return lastChanceResolve(type, candidates, "deserializers");
    }

    @Override
    public Serializer.EncoderContext newEncoderContext(@Nullable Class<?> view) {
        if (view != null && view != Object.class) {
            return new DefaultEncoderContext(this) {
                @Override
                public boolean hasView(Class<?>... views) {
                    for (Class<?> candidate : views) {
                        if (candidate.isAssignableFrom(view)) {
                            return true;
                        }
                    }
                    return false;
                }
            };
        }
        return new DefaultEncoderContext(this);
    }

    @Override
    public Deserializer.DecoderContext newDecoderContext(@Nullable Class<?> view) {
        if (view != null && view != Object.class) {
            return new DefaultDecoderContext(this) {
                @Override
                public boolean hasView(Class<?>... views) {
                    for (Class<?> candidate : views) {
                        if (candidate.isAssignableFrom(view)) {
                            return true;
                        }
                    }
                    return false;
                }
            };
        }
        return new DefaultDecoderContext(this);
    }

    @Override
    public ConversionService getConversionService() {
        return this.conversionService;
    }

    @Internal
    public final SerdeConfiguration getSerdeConfiguration() {
        return serdeConfiguration;
    }

    @Internal
    final SerializationConfiguration getSerializationConfiguration() {
        return serializationConfiguration;
    }

    @Internal
    final DeserializationConfiguration getDeserializationConfiguration() {
        return deserializationConfiguration;
    }

    final Optional<SerdeConfiguration> optionalSerdeConfiguration() {
        return optionalSerdeConfiguration;
    }

    final Optional<SerializationConfiguration> optionalSerializationConfiguration() {
        return optionalSerializationConfiguration;
    }

    final Optional<DeserializationConfiguration> optionalDeserializationConfiguration() {
        return optionalDeserializationConfiguration;
    }

    final Set<SerializationConfiguration.Feature> serializationFeatures() {
        return serializationFeatures;
    }

    final Set<DeserializationConfiguration.Feature> deserializationFeatures() {
        return deserializationFeatures;
    }

    /**
     * Records a serde resolved from a bean of the application as a user serde. A serde bean declared {@code @Internal}
     * belongs to a Micronaut module, as the serdes of Micronaut Serialization and the generated serdes do.
     *
     * @param definition The bean definition the serde was resolved from
     * @param serde      The serde
     */
    private static void markUserSerde(BeanDefinition<?> definition, Object serde) {
        if (!definition.hasDeclaredAnnotation(Internal.class)) {
            UserSerdes.mark(serde.getClass());
        }
    }

    /**
     * Marks the serdes created with the context as bound to the document when a lookup returns a user serde. A
     * user serde's {@code createSpecific} can return an instance that keeps the context, or state of one document,
     * so the serdes created with it must not be cached across documents. A user serde is one the registry resolved
     * from a bean of the application, see {@link #markUserSerde}; the serdes Micronaut Serialization registers and
     * the generated serdes are not.
     *
     * @param context The encoder or decoder context of the lookup
     * @param serde   The serde found
     * @param <S>     The serde type
     * @return The serde
     */
    static <S> S trackUserSerde(Object context, S serde) {
        if (UserSerdes.isUser(serde.getClass())) {
            DocumentContextTracker.markDocumentBound(context);
        }
        return serde;
    }

    /**
     * Creates the beans of a serde definition that takes the context and the type as constructor arguments, the way
     * {@link BeanContext#createBean(Class, Object...)} creates a bean once it has found its definition. The registry
     * has already selected the definition, so it is not looked up again for every specific serde.
     *
     * <p>This uses the internal instantiation API of the bean context. Once Micronaut provides
     * {@code BeanContext#createBean(BeanDefinition, Object...)}, the factory can call it instead.</p>
     *
     * @param beanContext         The bean context
     * @param beanDefinition      The serde definition
     * @param contextName         The name of the context argument
     * @param typeName            The name of the type argument
     * @param createdByDefinition Whether the bean is created from the definition, otherwise by the bean context
     * @param contextBound        Whether the bean may keep the context it is created with, such as a user serde
     * @param <T>                 The serde type
     */
    private record SpecificBeanFactory<T>(BeanContext beanContext,
                                          ParametrizedInstantiatableBeanDefinition<T> beanDefinition,
                                          String contextName,
                                          String typeName,
                                          boolean createdByDefinition,
                                          boolean contextBound) {

        T create(Object context, Argument<?> type) {
            if (contextBound) {
                ContextBoundSerdes.created();
            }
            if (!GeneratedSerde.class.isAssignableFrom(beanDefinition.getBeanType())) {
                // A user serde can keep the context it is created with
                DocumentContextTracker.markDocumentBound(context);
            }
            if (!createdByDefinition) {
                return beanContext.createBean(beanDefinition.getBeanType(), context, type);
            }
            try (BeanResolutionContext resolutionContext = new DefaultBeanResolutionContext(beanContext, beanDefinition)) {
                Qualifier<T> declaredQualifier = beanDefinition.getDeclaredQualifier();
                if (declaredQualifier != null && !AnyQualifier.INSTANCE.equals(declaredQualifier)) {
                    resolutionContext.setCurrentQualifier(declaredQualifier);
                }
                T bean = beanDefinition.instantiate(resolutionContext, beanContext, Map.of(contextName, context, typeName, type));
                if (beanDefinition instanceof ValidatedBeanDefinition<T> validatedBeanDefinition) {
                    bean = validatedBeanDefinition.validate(resolutionContext, bean);
                }
                return bean;
            }
        }
    }

    private record SpecificBeanSerializer(SpecificBeanFactory<Serializer> factory)
        implements CustomizableSerializer<Object>, FormattedSerializer<Object> {

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public Serializer<Object> createSpecific(Serializer.EncoderContext context,
                                                 Argument<? extends Object> type) throws SerdeException {
            Serializer serializer = factory.create(context, type);
            return serializer.createSpecific(context, type);
        }

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public Serializer<Object> createSpecific(Serializer.EncoderContext context,
                                                 Argument<? extends Object> type,
                                                 FormatConfiguration format) throws SerdeException {
            Serializer serializer = factory.create(context, type);
            if (serializer instanceof FormattedSerializer formattedSerializer) {
                return formattedSerializer.createSpecific(context, type, format);
            }
            return serializer.createSpecific(context, type);
        }
    }

    private record SpecificBeanDeserializer(SpecificBeanFactory<Deserializer> factory)
        implements CustomizableDeserializer<Object>, FormattedDeserializer<Object> {

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public Deserializer<Object> createSpecific(Deserializer.DecoderContext context,
                                                   Argument<? super Object> type) throws SerdeException {
            Deserializer deserializer = factory.create(context, type);
            return deserializer.createSpecific(context, type);
        }

        @Override
        @SuppressWarnings({"unchecked", "rawtypes"})
        public Deserializer<Object> createSpecific(Deserializer.DecoderContext context,
                                                   Argument<? super Object> type,
                                                   FormatConfiguration format) throws SerdeException {
            Deserializer deserializer = factory.create(context, type);
            if (deserializer instanceof FormattedDeserializer formattedDeserializer) {
                return formattedDeserializer.createSpecific(context, type, format);
            }
            return deserializer.createSpecific(context, type);
        }
    }

    private static final class InternalSerdeBeanDefinition<T> implements BeanDefinition<T> {
        /**
         * The annotation metadata of each order. Every built-in serde registers three definitions,
         * so sharing the metadata keeps it to a few instances.
         */
        private static final Map<Integer, AnnotationMetadata> ORDER_METADATA = new ConcurrentHashMap<>();

        private final Class<T> container;
        private final Argument<?> typeArgument;
        private final T value;
        private final List<Argument<?>> typeParameters;
        private final AnnotationMetadata annotationMetadata;
        @Nullable
        private Argument<?> argument;

        private InternalSerdeBeanDefinition(Argument<?> typeArgument,
                                            Class<T> container,
                                            T value,
                                            int order) {
            this.container = container;
            this.value = value;
            this.typeArgument = typeArgument;
            this.typeParameters = List.of(typeArgument);
            if (order == 0) {
                order = 10; // Assign internal serdes to a lower priority
            }
            annotationMetadata = ORDER_METADATA.computeIfAbsent(order, InternalSerdeBeanDefinition::orderMetadata);
        }

        private static AnnotationMetadata orderMetadata(Integer order) {
            MutableAnnotationMetadata mutableAnnotationMetadata = new MutableAnnotationMetadata();
            mutableAnnotationMetadata.addAnnotation(Order.class.getName(), Map.of("value", order));
            return mutableAnnotationMetadata;
        }

        @Override
        public AnnotationMetadata getAnnotationMetadata() {
            return annotationMetadata;
        }

        @Override
        public Argument<T> asArgument() {
            Argument<?> resolved = argument;
            if (resolved == null) {
                // Created on demand: the registry matches the type argument, not this one
                resolved = Argument.of(container, typeArgument);
                argument = resolved;
            }
            return (Argument<T>) resolved;
        }

        @Override
        public List<Argument<?>> getTypeArguments() {
            return typeParameters;
        }

        @Override
        public List<Argument<?>> getTypeArguments(Class<?> type) {
            if (type == Serializer.class || type == Deserializer.class) {
                return typeParameters;
            }
            return List.of();
        }

        @Override
        public Class<T> getBeanType() {
            return (Class) Serde.class;
        }

        @Override
        public boolean isEnabled(BeanContext context, @Nullable BeanResolutionContext resolutionContext) {
            return true;
        }

        @Override
        public String toString() {
            return asArgument().getTypeName();
        }

    }

    // Prevent type check thrashing
    private record SerializerWrapper(Serializer<?> serializer) {
    }
}
