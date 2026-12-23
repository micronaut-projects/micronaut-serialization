package io.micronaut.serde.support

import io.micronaut.context.ApplicationContext
import io.micronaut.context.RuntimeBeanDefinition
import io.micronaut.context.exceptions.BeanInstantiationException
import io.micronaut.context.exceptions.NonUniqueBeanException
import io.micronaut.context.reload.ClassChange
import io.micronaut.context.reload.ClassChangeEvent
import io.micronaut.context.reload.ReloadStrategy
import io.micronaut.core.beans.BeanIntrospection
import io.micronaut.core.type.Argument
import io.micronaut.inject.qualifiers.PrimaryQualifier
import io.micronaut.json.JsonMapper
import io.micronaut.serde.Decoder
import io.micronaut.serde.Deserializer
import io.micronaut.serde.Encoder
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.Serde
import io.micronaut.serde.SerdeRegistry
import io.micronaut.serde.Serializer
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback
import io.micronaut.serde.support.watch.MapperHolder
import io.micronaut.serde.support.watch.PrototypeCallbackFactory
import io.micronaut.serde.support.watch.WatchedGenre
import io.micronaut.serde.support.watch.WatchedImportedGenre
import io.micronaut.serde.support.watch.WatchedValue
import io.micronaut.serde.support.watch.imports.WatchedImports
import io.micronaut.serde.util.GeneratedSerdeEnumUtil
import spock.lang.Specification

import java.util.function.Supplier

class SerdeRegistryWatchSpec extends Specification {

    private static final Argument<Point> POINT = Argument.of(Point)

    void "in development mode a serializer registered at runtime is used by a freshly resolved mapper"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        ObjectMapper mapper = context.getBean(ObjectMapper)

        expect: 'the reloader exists only in development mode'
        context.containsBean(DevelopmentSerdeReloader)
        !(registry.findSerializer(POINT) instanceof PointSerde)

        when:
        PointSerde serde = register(context)
        SerdeRegistry rebuilt = context.getBean(SerdeRegistry)
        ObjectMapper fresh = context.getBean(ObjectMapper)

        then: 'the registry and the mapper were recreated, and read the new definitions'
        !rebuilt.is(registry)
        !fresh.is(mapper)
        rebuilt.findSerializer(POINT).is(serde)
        rebuilt.findDeserializer(POINT).is(serde)
        fresh.writeValueAsString(new Point(x: 1, y: 2)) == '"1,2"'
        fresh.readValue('"3,4"', Point).x == 3

        and: 'the retired ones are left as they were: nothing on their path changed'
        !(registry.findSerializer(POINT) instanceof PointSerde)

        cleanup:
        context.close()
    }

    void "in development mode a context that does not track bean dependencies keeps the registry and the mapper, rather than replace them under the beans that received them"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(false)
            .start()
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        ObjectMapper mapper = context.getBean(ObjectMapper)

        expect:
        context.containsBean(DevelopmentSerdeReloader)

        when:
        register(context)

        then: 'nothing is recreated: the change is read after a restart'
        context.getBean(SerdeRegistry).is(registry)
        context.getBean(ObjectMapper).is(mapper)
        !(registry.findSerializer(POINT) instanceof PointSerde)

        cleanup:
        context.close()
    }

    void "a bean that received the mapper is recreated on top of the new one through the dependency graph"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.holder': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedValue> type = Argument.of(WatchedValue)
        MapperHolder holder = context.getBean(MapperHolder)

        expect:
        new String(holder.mapper.writeValueAsBytes(type, new WatchedValue("a"))) == '{"name":"a"}'

        when: 'a serializer that takes precedence over the generated one is registered'
        Serializer<WatchedValue> serializer = { encoder, ctx, t, value -> encoder.encodeString("custom") } as Serializer<WatchedValue>
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(Serializer, (Supplier<Serializer>) { serializer })
            .typeArguments(type)
            .qualifier(PrimaryQualifier.INSTANCE)
            .build())
        MapperHolder recreated = context.getBean(MapperHolder)

        then: 'the holder was destroyed with the mapper it received, and the next one gets the new mapper'
        !recreated.is(holder)
        recreated.mapper.is(context.getBean(JsonMapper))
        new String(recreated.mapper.writeValueAsBytes(type, new WatchedValue("a"))) == '"custom"'

        cleanup:
        context.close()
    }

    void "a class change applied in place that retires a loader rebuilds the registry, and a restart or an unrelated redefinition does not"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        SerdeRegistry registry = context.getBean(SerdeRegistry)

        when: 'the application restarts: the new context has a new registry'
        context.publishEvent(classChange([WatchedValue.classLoader] as Set, [], ReloadStrategy.RESTART))

        then:
        context.getBean(SerdeRegistry).is(registry)

        when: 'a class that is not serializable is redefined in place, which retires no loader'
        context.publishEvent(classChange([] as Set, [new ClassChange(SerdeRegistryWatchSpec.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then:
        context.getBean(SerdeRegistry).is(registry)

        when: 'a serializable type is redefined in place'
        context.publishEvent(classChange([] as Set, [new ClassChange(WatchedValue.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))
        SerdeRegistry afterRedefinition = context.getBean(SerdeRegistry)

        then:
        !afterRedefinition.is(registry)

        when: 'a reload retires the loader of the test classes'
        context.publishEvent(classChange([WatchedValue.classLoader] as Set, [], ReloadStrategy.RELOAD))

        then: 'the registry, which caches serdes by class, is replaced'
        !context.getBean(SerdeRegistry).is(afterRedefinition)

        cleanup:
        context.close()
    }

    void "outside development mode there is no reloader and the registry reads the definitions once, as it always has"() {
        given:
        ApplicationContext context = ApplicationContext.run()
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        ObjectMapper mapper = context.getBean(ObjectMapper)

        expect:
        !context.containsBean(DevelopmentSerdeReloader)
        !(registry.findSerializer(POINT) instanceof PointSerde)

        when:
        register(context)

        then:
        context.getBean(SerdeRegistry).is(registry)
        context.getBean(ObjectMapper).is(mapper)
        !(registry.findSerializer(POINT) instanceof PointSerde)
        !(registry.findDeserializer(POINT) instanceof PointSerde)

        cleanup:
        context.close()
    }

    void "a registry an eager bean resolved before the reloader watched is rebuilt when it misses a definition registered in between"() {
        given:
        EagerSerializerRegistrar.registryActiveBeforeReloader = false
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.eager': true)
            .beanDependencyTrackingEnabled(true)
            .start()

        expect: 'the registry was built before the serializer was registered and before the reloader watched'
        EagerSerializerRegistrar.registryActiveBeforeReloader

        and: 'the reloader rebuilt it once it started watching, so a mapper resolved now reads the serializer'
        context.getBean(ObjectMapper).writeValueAsString(new WatchedValue("a")) == '"eager"'

        cleanup:
        context.close()
    }

    void "a registry built from the current definitions is not rebuilt when the reloader starts watching"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        DefaultSerdeRegistry registry = context.getBean(DefaultSerdeRegistry)

        expect:
        registry.isBuiltFromCurrentDefinitions()

        when:
        register(context)

        then: 'the retired registry no longer matches the definitions, and the rebuilt one does'
        !registry.isBuiltFromCurrentDefinitions()
        context.getBean(DefaultSerdeRegistry).isBuiltFromCurrentDefinitions()

        cleanup:
        context.close()
    }

    void "a registry given one pre-instantiate callback is not built from the current definitions once another takes its place"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        SerdeDeserializationPreInstantiateCallback first = { introspection, args -> } as SerdeDeserializationPreInstantiateCallback
        SerdeDeserializationPreInstantiateCallback second = { introspection, args -> } as SerdeDeserializationPreInstantiateCallback

        when:
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(SerdeDeserializationPreInstantiateCallback, (Supplier<SerdeDeserializationPreInstantiateCallback>) { first }).build())
        DefaultSerdeRegistry withFirst = context.getBean(DefaultSerdeRegistry)

        then:
        withFirst.isBuiltFromCurrentDefinitions()

        when:
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(SerdeDeserializationPreInstantiateCallback, (Supplier<SerdeDeserializationPreInstantiateCallback>) { second })
            .qualifier(PrimaryQualifier.INSTANCE)
            .build())

        then: 'a callback is present either way, but it is no longer the one the registry gave its deserializers'
        !withFirst.isBuiltFromCurrentDefinitions()
        context.getBean(DefaultSerdeRegistry).isBuiltFromCurrentDefinitions()

        cleanup:
        context.close()
    }

    void "a registry that a primary callback registered while it resolves the first makes stale is built again with the primary only in development mode (#devMode)"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': devMode)
            .beanDependencyTrackingEnabled(true)
            .start()
        List<String> called = []
        SerdeDeserializationPreInstantiateCallback second = { introspection, args -> called << 'second' } as SerdeDeserializationPreInstantiateCallback
        SerdeDeserializationPreInstantiateCallback first = { introspection, args -> called << 'first' } as SerdeDeserializationPreInstantiateCallback
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(SerdeDeserializationPreInstantiateCallback, (Supplier<SerdeDeserializationPreInstantiateCallback>) {
            // the primary callback is registered once the first is resolved, before the registry asks for its definition
            context.registerBeanDefinition(RuntimeBeanDefinition.builder(SerdeDeserializationPreInstantiateCallback, (Supplier<SerdeDeserializationPreInstantiateCallback>) { second })
                .qualifier(PrimaryQualifier.INSTANCE)
                .build())
            first
        }).build())

        when: 'the registry is created, and then a mapper, which reads a value through it'
        DefaultSerdeRegistry registry = context.getBean(DefaultSerdeRegistry)
        context.getBean(ObjectMapper).readValue('{"name":"a"}', WatchedValue)

        then: 'in development mode the registry the context holds is built from the current definitions, with the primary'
        context.getBean(SerdeDeserializationPreInstantiateCallback).is(second)
        registry.isBuiltFromCurrentDefinitions() == devMode
        called == [devMode ? 'second' : 'first']

        cleanup:
        context.close()

        where:
        devMode << [true, false]
    }

    void "two pre-instantiate callbacks of equal precedence fail the registry, in development mode or not (#devMode)"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': devMode)
            .beanDependencyTrackingEnabled(true)
            .start()
        2.times {
            SerdeDeserializationPreInstantiateCallback callback = { introspection, args -> } as SerdeDeserializationPreInstantiateCallback
            context.registerBeanDefinition(RuntimeBeanDefinition.builder(SerdeDeserializationPreInstantiateCallback, (Supplier<SerdeDeserializationPreInstantiateCallback>) { callback }).build())
        }

        when:
        context.getBean(DefaultSerdeRegistry)

        then: 'the lookup is ambiguous, as an optional lookup of the callback finds it'
        def e = thrown(BeanInstantiationException)
        causes(e).any { it instanceof NonUniqueBeanException }

        cleanup:
        context.close()

        where:
        devMode << [false, true]
    }

    void "a registry holding a prototype callback is checked without creating another"() {
        given:
        PrototypeCallbackFactory.CREATED.set(0)
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.prototype-callback': true)
            .beanDependencyTrackingEnabled(true)
            .start()

        when: 'the registry is created, and checked as it is'
        DefaultSerdeRegistry registry = context.getBean(DefaultSerdeRegistry)

        then: 'one callback was created, the one the registry holds, and checking it again creates none'
        registry.isBuiltFromCurrentDefinitions()
        PrototypeCallbackFactory.CREATED.get() == 1

        cleanup:
        context.close()
    }

    void "a callback factory that disables its callback leaves the mapper without one, in development mode or not (#devMode)"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': devMode, 'serde.watch.disabled-callback': true)
            .beanDependencyTrackingEnabled(true)
            .start()

        expect:
        context.getBean(ObjectMapper).readValue('{"name":"a"}', WatchedValue).name() == 'a'
        context.getBean(DefaultSerdeRegistry).isBuiltFromCurrentDefinitions()

        cleanup:
        context.close()

        where:
        devMode << [false, true]
    }

    void "a class change in place forgets the lookup of an enum whose introspection it redefines, and a restart does not"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        ObjectMapper mapper = context.getBean(ObjectMapper)
        String introspection = WatchedGenre.package.name + '.$' + WatchedGenre.simpleName + '$Introspection'

        when: 'the enum is read, and its lookup built'
        WatchedGenre read = mapper.readValue('"MYSTERY"', WatchedGenre)
        WatchedGenre resolved = GeneratedSerdeEnumUtil.enumValueOf(WatchedGenre, 'SCI_FI', null)
        Object lookup = enumLookup(WatchedGenre)

        then:
        read == WatchedGenre.MYSTERY
        resolved == WatchedGenre.SCI_FI

        when: 'the application restarts: its classes are not redefined in place'
        context.publishEvent(classChange([] as Set, [new ClassChange(introspection, ClassChange.Kind.MODIFIED)], ReloadStrategy.RESTART))

        then:
        enumLookup(WatchedGenre).is(lookup)

        when: 'the introspection of the enum is redefined in place, as an edit of a serialized name does'
        context.publishEvent(classChange([] as Set, [new ClassChange(introspection, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then: 'the next lookup is built again from the current metadata'
        !enumLookup(WatchedGenre).is(lookup)
        GeneratedSerdeEnumUtil.enumValueOf(WatchedGenre, 'SCI_FI', null) == WatchedGenre.SCI_FI

        cleanup:
        context.close()
    }

    void "the enum lookup forgotten is that of the enum the new loader defines, which the reloading thread's loader does not see"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        ClassLoader parent = WatchedGenre.classLoader
        ClassLoader child = new ChildFirstLoader(parent, 'WatchedGenre')
        Class<?> childGenre = child.loadClass(WatchedGenre.name)
        String introspection = WatchedGenre.package.name + '.$' + WatchedGenre.simpleName + '$Introspection'
        Thread thread = Thread.currentThread()
        ClassLoader previous = thread.contextClassLoader

        expect: 'the child defines its own enum, beside the one the parent loader sees'
        !childGenre.is(WatchedGenre)

        when: 'the reloading thread reads through the parent loader'
        Object childLookup = enumLookup(childGenre)
        Object parentLookup = enumLookup(WatchedGenre)
        thread.contextClassLoader = parent
        context.publishEvent(new ClassChangeEvent(SerdeRegistryWatchSpec, [] as Set, child,
            [new ClassChange(introspection, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then: 'the enum of the new generation is the one whose lookup is built again'
        !enumLookup(childGenre).is(childLookup)
        enumLookup(WatchedGenre).is(parentLookup)

        cleanup:
        thread.contextClassLoader = previous
        context.close()
    }

    void "a class change in place forgets the lookup of an imported enum, whose introspection another package names"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        String introspection = BeanIntrospection.getIntrospection(WatchedImportedGenre).getClass().name

        expect: 'the introspection is not beside the enum, nor named after it alone'
        introspection.startsWith(WatchedImports.package.name + '.')

        when:
        GeneratedSerdeEnumUtil.enumValueOf(WatchedImportedGenre, 'DRAMA', null)
        Object lookup = enumLookup(WatchedImportedGenre)
        context.publishEvent(classChange([] as Set, [new ClassChange(introspection, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then:
        !enumLookup(WatchedImportedGenre).is(lookup)

        cleanup:
        context.close()
    }

    private static Object enumLookup(Class<?> type) {
        // the lookup kept on the class, read for the test only: nothing else exposes it
        def field = GeneratedSerdeEnumUtil.getDeclaredField('ENUM_LOOKUPS')
        field.accessible = true
        return ((ClassValue<?>) field.get(null)).get(type)
    }

    private static ClassChangeEvent classChange(Set<ClassLoader> retired, List<ClassChange> changes, ReloadStrategy strategy) {
        return new ClassChangeEvent(SerdeRegistryWatchSpec, retired, WatchedValue.classLoader, changes, strategy)
    }

    private static PointSerde register(ApplicationContext context) {
        PointSerde serde = new PointSerde()
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(Serializer, (Supplier<Serializer>) { serde })
            .typeArguments(POINT)
            .build())
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(Deserializer, (Supplier<Deserializer>) { serde })
            .typeArguments(POINT)
            .build())
        return serde
    }

    /**
     * Defines the classes whose name holds a marker itself, from the parent's bytes, as the loader of a new
     * generation does, and leaves every other class to the parent.
     */
    static class ChildFirstLoader extends ClassLoader {

        private final String marker

        ChildFirstLoader(ClassLoader parent, String marker) {
            super(parent)
            this.marker = marker
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (!name.contains(marker)) {
                    return super.loadClass(name, resolve)
                }
                Class<?> loaded = findLoadedClass(name)
                if (loaded == null) {
                    byte[] bytes = parent.getResourceAsStream(name.replace('.', '/') + '.class').withCloseable { it.readAllBytes() }
                    loaded = defineClass(name, bytes, 0, bytes.length)
                }
                return loaded
            }
        }
    }

    static class Point {
        int x
        int y
    }

    static class PointSerde implements Serde<Point> {

        @Override
        Point deserialize(Decoder decoder, Deserializer.DecoderContext context, Argument<? super Point> type) {
            String[] parts = decoder.decodeString().split(',')
            return new Point(x: parts[0] as int, y: parts[1] as int)
        }

        @Override
        void serialize(Encoder encoder, Serializer.EncoderContext context, Argument<? extends Point> type, Point value) {
            encoder.encodeString(value.x + ',' + value.y)
        }
    }

    private static List<Throwable> causes(Throwable throwable) {
        List<Throwable> chain = []
        for (Throwable current = throwable; current != null && !chain.contains(current); current = current.cause) {
            chain << current
        }
        chain
    }
}
