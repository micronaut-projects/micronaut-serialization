package io.micronaut.serde.support

import io.micronaut.context.ApplicationContext
import io.micronaut.context.BeanRegistration
import io.micronaut.context.ConfigurableBeanContext
import io.micronaut.context.DefaultBeanContext
import io.micronaut.context.RuntimeBeanDefinition
import io.micronaut.context.WatchableBeanContext
import io.micronaut.context.exceptions.BeanInstantiationException
import io.micronaut.context.exceptions.NonUniqueBeanException
import io.micronaut.context.reload.ClassChange
import io.micronaut.context.reload.ClassChangeEvent
import io.micronaut.context.reload.ReloadStrategy
import io.micronaut.core.beans.BeanIntrospection
import io.micronaut.core.type.Argument
import io.micronaut.inject.qualifiers.PrimaryQualifier
import io.micronaut.inject.qualifiers.Qualifiers
import io.micronaut.json.JsonMapper
import io.micronaut.json.codec.JsonMediaTypeCodec
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.serde.Decoder
import io.micronaut.serde.Deserializer
import io.micronaut.serde.Encoder
import io.micronaut.serde.ObjectMapper
import io.micronaut.serde.Serde
import io.micronaut.serde.SerdeRegistry
import io.micronaut.serde.Serializer
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback
import io.micronaut.serde.support.watch.CloneHolder
import io.micronaut.serde.support.watch.ConsumerHolder
import io.micronaut.serde.support.watch.CycleA
import io.micronaut.serde.support.watch.CycleB
import io.micronaut.serde.support.watch.CycleConsumer
import io.micronaut.serde.support.watch.CycleDependent
import io.micronaut.serde.support.watch.CycleDependentOwner
import io.micronaut.serde.support.watch.CycleOwner
import io.micronaut.serde.support.watch.CycleOwnerConsumer
import io.micronaut.serde.support.watch.EachMapper
import io.micronaut.serde.support.watch.EachMapperHolder
import io.micronaut.serde.support.watch.LazyCloneHolder
import io.micronaut.serde.support.watch.MapperHolder
import io.micronaut.serde.support.watch.MapperHoldingApplication
import io.micronaut.serde.support.watch.WatchedCode
import io.micronaut.serde.support.watch.WatchedCreated
import io.micronaut.serde.support.watch.WatchedLabelled
import io.micronaut.serde.support.watch.WatchedLevel
import io.micronaut.serde.support.watch.PrototypeCallbackFactory
import io.micronaut.serde.support.watch.PrototypeOwner
import io.micronaut.serde.support.watch.ProvidedPartConsumer
import io.micronaut.serde.support.watch.ProvidedPartOwner
import io.micronaut.serde.support.watch.ProviderPrototypeOwner
import io.micronaut.serde.support.watch.RuntimeRegistryHolder
import io.micronaut.serde.support.watch.SupplierHolder
import io.micronaut.serde.support.watch.WatchedGenre
import io.micronaut.serde.support.watch.WatchedImportedGenre
import io.micronaut.serde.support.watch.WatchedOuter
import io.micronaut.serde.support.watch.WatchedStage
import io.micronaut.serde.support.watch.WatchedStages
import io.micronaut.serde.support.watch.WatchedTitle
import io.micronaut.serde.support.watch.WatchedTitles
import io.micronaut.serde.support.watch.WatchedValue
import io.micronaut.serde.support.watch.WrappedConsumer
import io.micronaut.serde.exceptions.SerdeException
import io.micronaut.serde.support.watch.imports.WatchedImports
import io.micronaut.serde.util.GeneratedSerdeEnumUtil
import spock.lang.Specification
import spock.util.environment.RestoreSystemProperties

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.function.Supplier

class SerdeRegistryWatchSpec extends Specification {

    private static final Argument<Point> POINT = Argument.of(Point)
    private static final String CONTEXT_INTROSPECTIONS = "micronaut.introspections.use.context.classloader"
    private static final String INTROSPECTION = WatchedValue.package.name + '.$WatchedValue$Introspection'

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

    void "a bean holding a mapper cloned with cloneWithConfiguration serializes with the new serdes after a reload, whether it received the mapper or a provider of it"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.clone-holder': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedValue> type = Argument.of(WatchedValue)
        CloneHolder holder = context.getBean(CloneHolder)
        LazyCloneHolder lazyHolder = context.getBean(LazyCloneHolder)

        expect:
        json(holder.clone, type) == '{"name":"a"}'
        json(lazyHolder.clone, type) == '{"name":"a"}'

        when: 'the introspection of the serializable class is changed in place'
        context.publishEvent(classChange([] as Set, [new ClassChange(INTROSPECTION, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))
        CloneHolder afterChange = context.getBean(CloneHolder)
        LazyCloneHolder lazyAfterChange = context.getBean(LazyCloneHolder)

        then: 'both holders were recreated, so that their clones are made from the new registry'
        !afterChange.is(holder)
        !lazyAfterChange.is(lazyHolder)
        json(afterChange.clone, type) == '{"name":"a"}'
        json(lazyAfterChange.clone, type) == '{"name":"a"}'

        when: 'a serializer that takes precedence over the generated one is registered'
        Serializer<WatchedValue> serializer = { encoder, ctx, t, value -> encoder.encodeString("custom") } as Serializer<WatchedValue>
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(Serializer, (Supplier<Serializer>) { serializer })
            .typeArguments(type)
            .qualifier(PrimaryQualifier.INSTANCE)
            .build())

        then: 'the clones of the recreated holders use it'
        json(context.getBean(CloneHolder).clone, type) == '"custom"'
        json(context.getBean(LazyCloneHolder).clone, type) == '"custom"'

        and: 'a clone the retired holder made keeps the registry it was made from: nothing on its path changed'
        json(lazyAfterChange.clone, type) == '{"name":"a"}'

        cleanup:
        context.close()
    }

    void "a holder that holds another holder through a provider is recreated after it, so that it keeps the new one"() {
        given: "the consumer keeps the supplier it resolved as it was created, and both hold the mapper through a provider"
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.ordered': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedValue> type = Argument.of(WatchedValue)
        ConsumerHolder consumer = context.getBean(ConsumerHolder)
        SupplierHolder supplier = consumer.supplier
        json(supplier.clone, type)
        ProviderHolders search = providerHolders(context)
        BeanRegistration<?> consumerRegistration = context.findBeanRegistration(consumer).get()
        BeanRegistration<?> supplierRegistration = context.findBeanRegistration(supplier).get()

        expect: "both are found for the registry, and the supplier comes first even when the consumer is found first"
        search.holdersOf([context.getActiveBeanRegistrations(SerdeRegistry).first()]).first()*.bean().toSet() == [consumer, supplier].toSet()
        sameBeans(search.recreationOrder(context.getActiveBeanRegistrations(SerdeRegistry).toList(), [[consumerRegistration, supplierRegistration]]).collect { it*.bean() }.flatten(), [supplier, consumer])

        when: 'a serializer that takes precedence over the generated one is registered'
        registerCustom(context, type)
        ConsumerHolder recreated = context.getBean(ConsumerHolder)

        then: "the consumer keeps the supplier that is current, whose clone uses the new serializer"
        !recreated.is(consumer)
        recreated.supplier.is(context.getBean(SupplierHolder))
        json(recreated.supplier.clone, type) == '"custom"'

        cleanup:
        context.close()
    }

    void "a holder that keeps a bean it builds again from a provider is recreated after the holder that bean keeps, even when found first"() {
        given: "the consumer keeps the wrapper, which receives the mapper and keeps the supplier, which holds the mapper through a provider"
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.wrapped': true, 'serde.watch.ordered': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedValue> type = Argument.of(WatchedValue)
        WrappedConsumer consumer = context.getBean(WrappedConsumer)
        SupplierHolder supplier = consumer.wrapper.supplier
        json(supplier.clone, type)
        ProviderHolders search = providerHolders(context)
        List<BeanRegistration<SerdeRegistry>> registries = context.getActiveBeanRegistrations(SerdeRegistry).toList()
        BeanRegistration<?> consumerRegistration = context.findBeanRegistration(consumer).get()
        BeanRegistration<?> supplierRegistration = context.findBeanRegistration(supplier).get()

        expect: "both are found for the registry, and the supplier comes first even when the consumer is found first"
        search.holdersOf(registries).first()*.bean().toSet().containsAll([consumer, supplier])
        sameGroups(search.recreationOrder(registries, [[consumerRegistration, supplierRegistration]]), [[supplier], [consumer]])

        when: 'a serializer that takes precedence over the generated one is registered'
        registerCustom(context, type)
        WrappedConsumer recreated = context.getBean(WrappedConsumer)

        then: "the wrapper the consumer built again keeps the supplier that is current, whose clone uses the new serializer"
        !recreated.is(consumer)
        recreated.wrapper.supplier.is(context.getBean(SupplierHolder))
        json(recreated.wrapper.supplier.clone, type) == '"custom"'

        cleanup:
        context.close()
    }

    void "holders that hold each other through providers are recreated before a holder that keeps one of them, even when it is found first"() {
        given: "A and B hold the mapper and each other through providers, A keeps the B it resolves as it is created, and the consumer keeps the A it resolves from a provider"
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.cycle': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedValue> type = Argument.of(WatchedValue)
        CycleConsumer consumer = context.getBean(CycleConsumer)
        CycleA a = consumer.a
        CycleB b = a.other
        json(a.mapper, type)
        ProviderHolders search = providerHolders(context)
        List<BeanRegistration<SerdeRegistry>> registries = context.getActiveBeanRegistrations(SerdeRegistry).toList()
        List<BeanRegistration<?>> found = [consumer, a, b].collect { context.findBeanRegistration(it).get() }

        expect: "all are found for the registry, and the cycle is one group, recreated before the consumer even when it is found first"
        search.holdersOf(registries).first()*.bean().toSet() == [consumer, a, b].toSet()
        sameGroups(search.recreationOrder(registries, [found]), [[a, b], [consumer]])

        when: 'a serializer that takes precedence over the generated one is registered'
        registerCustom(context, type)
        CycleConsumer recreated = context.getBean(CycleConsumer)

        then: "the consumer keeps the A that is current, which keeps the B that is current: both were retired before either was created again"
        !recreated.is(consumer)
        recreated.a.is(context.getBean(CycleA))
        !recreated.a.is(a)
        recreated.a.other.is(context.getBean(CycleB))
        !recreated.a.other.is(b)
        json(recreated.a.mapper, type) == '"custom"'

        cleanup:
        context.close()
    }

    void "retiring a cycle destroys an owner of a prototype that received a retired singleton before that singleton, even when the singleton is listed first"() {
        given: "the dependent receives A, and the owner owns a prototype that receives the dependent"
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.cycle': true, 'serde.watch.cycle-retire': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        CycleConsumer consumer = context.getBean(CycleConsumer)
        CycleA a = consumer.a
        CycleB b = a.other
        CycleDependentOwner owner = context.getBean(CycleDependentOwner)
        CycleDependent dependent = owner.user.dependent
        ProviderHolders search = providerHolders(context)
        List<BeanRegistration<?>> members = [a, b].collect { context.findBeanRegistration(it).get() }
        BeanRegistration<?> dependentRegistration = context.findBeanRegistration(dependent).get()
        BeanRegistration<?> ownerRegistration = context.findBeanRegistration(owner).get()
        List<BeanRegistration<?>> active = [dependentRegistration, ownerRegistration] +
            context.getActiveBeanRegistrations(Object).findAll { !it.is(dependentRegistration) && !it.is(ownerRegistration) }

        when:
        List<?> retired = search.retiredWith(members, active)*.bean()

        then: "the owner, whose prototype may use the dependent as it is destroyed, comes before the dependent, and both before A"
        positionOf(retired, owner) >= 0
        positionOf(retired, owner) < positionOf(retired, dependent)
        positionOf(retired, dependent) < positionOf(retired, a)

        cleanup:
        context.close()
    }

    void "retiring a cycle destroys a consumer that received an owner itself before the owner, whose prototype looks it up through a provider, even when the owner is listed first"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.cycle': true, 'serde.watch.cycle-owner': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        CycleConsumer cycleConsumer = context.getBean(CycleConsumer)
        CycleA a = cycleConsumer.a
        CycleB b = a.other
        CycleOwnerConsumer consumer = context.getBean(CycleOwnerConsumer)
        CycleOwner owner = consumer.owner
        ProviderHolders search = providerHolders(context)
        List<BeanRegistration<?>> members = [a, b].collect { context.findBeanRegistration(it).get() }
        BeanRegistration<?> ownerRegistration = context.findBeanRegistration(owner).get()
        BeanRegistration<?> consumerRegistration = context.findBeanRegistration(consumer).get()
        List<BeanRegistration<?>> active = [ownerRegistration, consumerRegistration] +
            context.getActiveBeanRegistrations(Object).findAll { !it.is(ownerRegistration) && !it.is(consumerRegistration) }

        when:
        List<?> retired = search.retiredWith(members, active)*.bean()

        then: "the consumer, which received the owner itself, comes first, then the owner, then A"
        positionOf(retired, consumer) >= 0
        positionOf(retired, consumer) < positionOf(retired, owner)
        positionOf(retired, owner) < positionOf(retired, a)

        cleanup:
        context.close()
    }

    void "retiring a cycle destroys a consumer that received an owner itself before the owner, which resolved through a provider a prototype receiving the consumer, even when the owner is listed first"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.cycle': true, 'serde.watch.cycle-provided-part': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        CycleConsumer cycleConsumer = context.getBean(CycleConsumer)
        CycleA a = cycleConsumer.a
        CycleB b = a.other
        ProvidedPartConsumer consumer = context.getBean(ProvidedPartConsumer)
        ProvidedPartOwner owner = consumer.owner
        owner.part
        ProviderHolders search = providerHolders(context)
        List<BeanRegistration<?>> members = [a, b].collect { context.findBeanRegistration(it).get() }
        BeanRegistration<?> ownerRegistration = context.findBeanRegistration(owner).get()
        BeanRegistration<?> consumerRegistration = context.findBeanRegistration(consumer).get()
        List<BeanRegistration<?>> active = [ownerRegistration, consumerRegistration] +
            context.getActiveBeanRegistrations(Object).findAll { !it.is(ownerRegistration) && !it.is(consumerRegistration) }

        when:
        List<?> retired = search.retiredWith(members, active)*.bean()

        then: "the consumer, which received the owner itself, comes first, then the owner, then A"
        positionOf(retired, consumer) >= 0
        positionOf(retired, consumer) < positionOf(retired, owner)
        positionOf(retired, owner) < positionOf(retired, a)

        cleanup:
        context.close()
    }

    void "retiring a cycle destroys the dependent active now, which was created again after the search was made"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.cycle': true, 'serde.watch.cycle-retire': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        CycleConsumer consumer = context.getBean(CycleConsumer)
        CycleA a = consumer.a
        CycleB b = a.other
        CycleDependent dependent = context.getBean(CycleDependent)
        ProviderHolders search = providerHolders(context)
        List<BeanRegistration<?>> members = [a, b].collect { context.findBeanRegistration(it).get() }

        when: 'the dependent is created again after the search took the singletons, as a recreation before the group may do'
        ((WatchableBeanContext) context).recreate(dependent)
        CycleDependent current = context.getBean(CycleDependent)
        List<?> retired = search.retiredWith(members, context.getActiveBeanRegistrations(Object))*.bean()

        then: "the dependent retired is the one active now, which received A"
        !current.is(dependent)
        positionOf(retired, current) >= 0
        positionOf(retired, dependent) < 0

        cleanup:
        context.close()
    }

    void "a singleton that keeps a prototype it resolves from a provider, which holds a mapper through a provider, is recreated"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.prototype': true, 'serde.watch.provider-prototype': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedValue> type = Argument.of(WatchedValue)
        ProviderPrototypeOwner owner = context.getBean(ProviderPrototypeOwner)

        expect:
        json(owner.holder.clone, type) == '{"name":"a"}'

        when: 'a serializer that takes precedence over the generated one is registered after the owner kept its prototype'
        registerCustom(context, type)
        ProviderPrototypeOwner recreated = context.getBean(ProviderPrototypeOwner)

        then: "the owner was recreated with a new prototype, whose clone uses the new serializer"
        !recreated.is(owner)
        json(recreated.holder.clone, type) == '"custom"'

        cleanup:
        context.close()
    }

    void "a holder of an EachBean mapper through a qualified provider is recreated with the mapper"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.each-holder': true, 'serde.watch.each.a.enabled': true, 'serde.watch.each.b.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedValue> type = Argument.of(WatchedValue)
        EachMapperHolder holder = context.getBean(EachMapperHolder)

        expect:
        holder.mapper.is(context.getBean(EachMapper, Qualifiers.byName('a')))
        json(holder.mapper.clone, type) == '{"name":"a"}'

        when: 'a serializer that takes precedence over the generated one is registered'
        registerCustom(context, type)
        EachMapperHolder recreated = context.getBean(EachMapperHolder)

        then: "the holder was recreated, and resolves the member created on the new mapper"
        !recreated.is(holder)
        recreated.mapper.is(context.getBean(EachMapper, Qualifiers.byName('a')))
        json(recreated.mapper.clone, type) == '"custom"'

        cleanup:
        context.close()
    }

    void "a singleton that owns a prototype holding a mapper through a provider is recreated"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.prototype': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedValue> type = Argument.of(WatchedValue)
        PrototypeOwner owner = context.getBean(PrototypeOwner)

        expect:
        json(owner.holder.clone, type) == '{"name":"a"}'

        when: 'a serializer that takes precedence over the generated one is registered'
        registerCustom(context, type)
        PrototypeOwner recreated = context.getBean(PrototypeOwner)

        then: "the owner was recreated with a new prototype, whose clone uses the new serializer"
        !recreated.is(owner)
        json(recreated.holder.clone, type) == '"custom"'

        cleanup:
        context.close()
    }

    void "a holder of a registry that the context cannot recreate is left as it is"() {
        given: "a registry registered at runtime, which the context does not recreate, held through a provider"
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.runtime-registry': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        SerdeRegistry runtime = [:] as SerdeRegistry
        context.registerSingleton(SerdeRegistry, runtime, Qualifiers.byName('runtime'))
        RuntimeRegistryHolder holder = context.getBean(RuntimeRegistryHolder)
        SerdeRegistry registry = context.getBean(DefaultSerdeRegistry)

        expect:
        holder.registry.is(runtime)

        when: 'a serializer is registered'
        register(context)

        then: "the default registry is rebuilt, and the holder, which holds only the registry that was kept, is not recreated"
        !context.getBean(DefaultSerdeRegistry).is(registry)
        context.getBean(RuntimeRegistryHolder).is(holder)

        cleanup:
        context.close()
    }

    private static boolean sameGroups(List<List<BeanRegistration<?>>> groups, List<List<?>> expected) {
        return groups.size() == expected.size() && (0..<groups.size()).every { sameBeans(groups[it]*.bean(), expected[it]) }
    }

    private static boolean sameBeans(List<?> beans, List<?> expected) {
        return beans.size() == expected.size() && (0..<beans.size()).every { beans[it].is(expected[it]) }
    }

    private static int positionOf(List<?> beans, Object bean) {
        return beans.findIndexOf { it.is(bean) }
    }

    private static ProviderHolders providerHolders(ApplicationContext context) {
        return new ProviderHolders(((ConfigurableBeanContext) context).findDependencyGraph().get(), context.getActiveBeanRegistrations(Object))
    }

    private static void registerCustom(ApplicationContext context, Argument<WatchedValue> type) {
        Serializer<WatchedValue> serializer = { encoder, ctx, t, value -> encoder.encodeString("custom") } as Serializer<WatchedValue>
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(Serializer, (Supplier<Serializer>) { serializer })
            .typeArguments(type)
            .qualifier(PrimaryQualifier.INSTANCE)
            .build())
    }

    private static String json(ObjectMapper mapper, Argument<WatchedValue> type) {
        return new String(mapper.writeValueAsBytes(type, new WatchedValue("a")))
    }

    void "a class change applied in place that retires a loader or changes an introspection rebuilds the registry, and a restart or a redefined method body does not"() {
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

        when: 'a serializable type is redefined in place with its structure kept'
        context.publishEvent(classChange([] as Set, [new ClassChange(WatchedValue.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then: 'what its serde reads is in generated classes, which did not change'
        context.getBean(SerdeRegistry).is(registry)

        when: 'its introspection changed in place'
        context.publishEvent(classChange([] as Set, [new ClassChange(INTROSPECTION, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))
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

    void "a method body redefined in a serializable class leaves the registry, the mappers and a running server as they are"() {
        given: "an application serving JSON, so that its mappers and the codecs holding them are in use"
        ApplicationContext context = serving()
        EmbeddedServer server = context.getBean(EmbeddedServer)
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        ObjectMapper mapper = context.getBean(ObjectMapper)

        expect:
        get(server) == '{"name":"a"}'

        when: 'the class is redefined with its structure kept: no generated class changed and no loader is retired'
        context.publishEvent(classChange([] as Set, [new ClassChange(WatchedValue.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then:
        context.running
        server.running
        context.getBean(SerdeRegistry).is(registry)
        context.getBean(ObjectMapper).is(mapper)
        get(server) == '{"name":"a"}'

        cleanup:
        context.close()
    }

    void "a method body redefined in an enum serialized by the value of a method rebuilds the registry, so that a bean holding a mapper warmed before the edit reads back what the new body writes"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.holder': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedCode> type = Argument.of(WatchedCode)
        MapperHolder holder = context.getBean(MapperHolder)
        JsonMapper warmed = holder.mapper

        expect: 'the mapper is warmed: its deserializer of the enum read the values of the constants once'
        new String(warmed.writeValueAsBytes(WatchedCode.ALPHA)) == '"v1-alpha"'
        warmed.readValue('"v1-alpha"', type) == WatchedCode.ALPHA

        when: 'the body of the value method is redefined in place, with the structure of the enum kept'
        WatchedCode.redefine('v2-')
        context.publishEvent(classChange([] as Set, [new ClassChange(WatchedCode.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))
        MapperHolder recreated = context.getBean(MapperHolder)

        then: 'the holder was recreated on a new mapper, which reads back what the new body writes'
        !recreated.is(holder)
        new String(recreated.mapper.writeValueAsBytes(WatchedCode.BETA)) == '"v2-beta"'
        recreated.mapper.readValue('"v2-beta"', type) == WatchedCode.BETA

        when: 'the retired mapper reads what the new body writes'
        warmed.readValue(new String(warmed.writeValueAsBytes(WatchedCode.BETA)), type)

        then: 'it rejects it, as the holder would have without the rebuild: its deserializer kept the old values'
        thrown(SerdeException)

        cleanup:
        WatchedCode.redefine('v1-')
        context.close()
    }

    void "a method body redefined in an enum that an explicit creator reads back keeps the registry, since its deserializer keeps no values"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        ObjectMapper mapper = context.getBean(ObjectMapper)

        expect: 'the enum is written by its value method and read back by its creator'
        mapper.writeValueAsString(WatchedCreated.ONE) == '"one"'
        mapper.readValue('"two"', WatchedCreated) == WatchedCreated.TWO

        when: 'its body is redefined in place'
        context.publishEvent(classChange([] as Set, [new ClassChange(WatchedCreated.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then:
        context.getBean(SerdeRegistry).is(registry)
        context.getBean(ObjectMapper).is(mapper)

        cleanup:
        context.close()
    }

    @RestoreSystemProperties
    void "a method body redefined in an enum that only the loader of the new generation sees rebuilds the registry"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        ClassLoader reloading = new HidingLoader(WatchedCode.classLoader, WatchedCode.simpleName)
        ClassLoader generation = new ChildFirstLoader(reloading, WatchedCode.classLoader, WatchedCode.simpleName)
        Thread thread = Thread.currentThread()
        ClassLoader previous = thread.contextClassLoader

        when: 'the reloading thread reads through a loader that does not see the enum'
        // as the development runtime has it: the shared introspector reads through the thread context loader
        System.setProperty(CONTEXT_INTROSPECTIONS, "true")
        thread.contextClassLoader = reloading
        context.publishEvent(new ClassChangeEvent(SerdeRegistryWatchSpec, [] as Set, generation,
            [new ClassChange(WatchedCode.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then: 'the enum is found through the loader of the new generation'
        !context.getBean(SerdeRegistry).is(registry)

        cleanup:
        thread.contextClassLoader = previous
        context.close()
    }

    void "a method body redefined in an interface that gives an enum its value method rebuilds the registry"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.holder': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedLevel> type = Argument.of(WatchedLevel)
        MapperHolder holder = context.getBean(MapperHolder)

        expect: 'the enum is serialized by the default method of the interface, and the mapper is warmed'
        new String(holder.mapper.writeValueAsBytes(WatchedLevel.LOW)) == '"v1-low"'
        holder.mapper.readValue('"v1-low"', type) == WatchedLevel.LOW

        when: 'only the interface is redefined in place'
        WatchedLabelled.redefine('v2-')
        context.publishEvent(classChange([] as Set, [new ClassChange(WatchedLabelled.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))
        MapperHolder recreated = context.getBean(MapperHolder)

        then: 'the enum is found through its hierarchy, and the new mapper reads back what the new body writes'
        !recreated.is(holder)
        new String(recreated.mapper.writeValueAsBytes(WatchedLevel.HIGH)) == '"v2-high"'
        recreated.mapper.readValue('"v2-high"', type) == WatchedLevel.HIGH

        cleanup:
        WatchedLabelled.redefine('v1-')
        context.close()
    }

    void "a method body redefined in a class that the value method of an enum calls rebuilds the registry"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.holder': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedTitle> type = Argument.of(WatchedTitle)
        MapperHolder holder = context.getBean(MapperHolder)

        expect: 'the value method leaves the value to a helper class, and the mapper is warmed'
        new String(holder.mapper.writeValueAsBytes(WatchedTitle.DRAFT)) == '"v1-draft"'
        holder.mapper.readValue('"v1-draft"', type) == WatchedTitle.DRAFT

        when: 'only the helper class is redefined in place'
        WatchedTitles.redefine('v2-')
        context.publishEvent(classChange([] as Set, [new ClassChange(WatchedTitles.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))
        MapperHolder recreated = context.getBean(MapperHolder)

        then: 'the enum is found by the class it refers to, and the new mapper reads back what the new body writes'
        !recreated.is(holder)
        new String(recreated.mapper.writeValueAsBytes(WatchedTitle.FINAL)) == '"v2-final"'
        recreated.mapper.readValue('"v2-final"', type) == WatchedTitle.FINAL

        cleanup:
        WatchedTitles.redefine('v1-')
        context.close()
    }

    void "a method body redefined in a class that the constant bodies of an enum call in their value method rebuilds the registry"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.holder': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        Argument<WatchedStage> type = Argument.of(WatchedStage)
        MapperHolder holder = context.getBean(MapperHolder)

        expect: 'the constants override the value method, which leaves the value to a helper the enum does not name'
        new String(holder.mapper.writeValueAsBytes(WatchedStage.OPEN)) == '"v1-open"'
        holder.mapper.readValue('"v1-open"', type) == WatchedStage.OPEN

        when: 'only the helper class is redefined in place'
        WatchedStages.redefine('v2-')
        context.publishEvent(classChange([] as Set, [new ClassChange(WatchedStages.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))
        MapperHolder recreated = context.getBean(MapperHolder)

        then: 'the enum is found by the class its constant bodies refer to'
        !recreated.is(holder)
        new String(recreated.mapper.writeValueAsBytes(WatchedStage.CLOSED)) == '"v2-closed"'
        recreated.mapper.readValue('"v2-closed"', type) == WatchedStage.CLOSED

        cleanup:
        WatchedStages.redefine('v1-')
        context.close()
    }

    void "a class change rebuilds the registry when the class file of a value enum cannot be read, since what it names is unknown"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        String marker = WatchedTitle.simpleName
        ClassLoader generation = new ChildFirstLoader(WatchedTitle.classLoader, marker) {
            @Override
            URL getResource(String name) {
                // defines the enum, from the bytes of its source, without exposing its class file
                return name.contains(marker) && name.endsWith('.class') ? null : super.getResource(name)
            }
        }

        when: 'a class the enum does not name is redefined in place'
        context.publishEvent(new ClassChangeEvent(SerdeRegistryWatchSpec, [] as Set, generation,
            [new ClassChange(WatchedTitle.package.name + '.WatchedUnrelated', ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then:
        !context.getBean(SerdeRegistry).is(registry)

        cleanup:
        context.close()
    }

    void "a class redefined whose name only starts the name of a value enum leaves the registry as it is"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        SerdeRegistry registry = context.getBean(SerdeRegistry)

        when: 'the name of every value enum of the package starts with it'
        context.publishEvent(classChange([] as Set,
            [new ClassChange(WatchedTitle.package.name + '.Watched', ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then:
        context.getBean(SerdeRegistry).is(registry)

        cleanup:
        context.close()
    }

    void "a class redefined beside a nested value enum, in the class enclosing both, leaves the registry as it is"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        SerdeRegistry registry = context.getBean(SerdeRegistry)

        when: 'the enum does not refer to the class beside it'
        context.publishEvent(classChange([] as Set,
            [new ClassChange(WatchedOuter.Service.name, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then:
        context.getBean(SerdeRegistry).is(registry)

        cleanup:
        context.close()
    }

    void "a generated class redefined in the package of a value enum, whose name starts with a dollar sign, leaves the registry as it is"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.holder': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        MapperHolder holder = context.getBean(MapperHolder)
        String definition = WatchedTitle.package.name + '.$WatchedService$Definition'

        when: 'the name has no enclosing class, only a package before its first dollar sign'
        context.publishEvent(classChange([] as Set, [new ClassChange(definition, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then: 'the package is not matched as a class every enum of it names'
        context.getBean(MapperHolder).is(holder)

        cleanup:
        context.close()
    }

    void "a change of what the serdes are built from keeps a running server up, and the beans that hold a mapper through a provider that the server needs are kept"() {
        given: "an application serving JSON: the JSON codec holds the mapper through a provider, and the server received the codecs"
        ApplicationContext context = serving()
        EmbeddedServer server = context.getBean(EmbeddedServer)
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        JsonMediaTypeCodec codec = context.getBean(JsonMediaTypeCodec)
        def type = Argument.of(WatchedValue)
        long refusals = ((DefaultBeanContext) context).refusedRecreations()

        expect:
        get(server) == '{"name":"a"}'

        when: "a serializer that takes precedence over the generated one is registered"
        Serializer<WatchedValue> serializer = { encoder, ctx, t, value -> encoder.encodeString("custom") } as Serializer<WatchedValue>
        context.registerBeanDefinition(RuntimeBeanDefinition.builder(Serializer, (Supplier<Serializer>) { serializer })
            .typeArguments(type)
            .qualifier(PrimaryQualifier.INSTANCE)
            .build())

        then: "the application is still up, on a new registry"
        context.running
        server.running
        !context.getBean(SerdeRegistry).is(registry)

        and: "the codec stays, since recreating it would destroy the server, which stops the context"
        context.getBean(JsonMediaTypeCodec).is(codec)

        and: "the context refused to recreate it and counted the refusal, from which a development runtime restarts the application"
        ((DefaultBeanContext) context).refusedRecreations() == refusals + 1

        and: "the mapper resolved next is on the new registry"
        new String(context.getBean(ObjectMapper).writeValueAsBytes(type, new WatchedValue("a"))) == '"custom"'

        and: "the server keeps serving, and its body handlers keep what they resolved until a restart"
        get(server) == '{"name":"a"}'

        cleanup:
        context.close()
    }

    void "a registry whose recreation would destroy the application is kept"() {
        given: "an application that received the mapper itself"
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'serde.watch.application': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        MapperHoldingApplication application = context.getBean(MapperHoldingApplication)
        SerdeRegistry registry = context.getBean(SerdeRegistry)
        long refusals = ((DefaultBeanContext) context).refusedRecreations()

        when:
        register(context)

        then: "nothing is recreated: the change is read after a restart"
        context.running
        context.getBean(MapperHoldingApplication).is(application)
        context.getBean(SerdeRegistry).is(registry)

        and: "the context refused each recreation, one for the serializer and one for the deserializer registered, and counted them, from which a development runtime restarts the application"
        ((DefaultBeanContext) context).refusedRecreations() == refusals + 2

        cleanup:
        context.close()
    }

    private static ApplicationContext serving() {
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true, 'micronaut.server.port': -1, 'serde.watch.controller': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        context.getBean(EmbeddedServer).start()
        return context
    }

    private static String get(EmbeddedServer server) {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(server.URI.resolve('/watched')).build(), HttpResponse.BodyHandlers.ofString()).body()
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

    void "a class change forgets the lookup of an enum whose introspection it redefines, in place or at a restart"() {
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

        when: 'the introspection of the enum is redefined in place, as an edit of a serialized name does'
        context.publishEvent(classChange([] as Set, [new ClassChange(introspection, ClassChange.Kind.MODIFIED)], ReloadStrategy.RELOAD))

        then: 'the next lookup is built again from the current metadata'
        !enumLookup(WatchedGenre).is(lookup)
        GeneratedSerdeEnumUtil.enumValueOf(WatchedGenre, 'SCI_FI', null) == WatchedGenre.SCI_FI

        when: 'the application restarts with a new introspection, while the class of the enum, here as in a library, stays'
        Object rebuilt = enumLookup(WatchedGenre)
        context.publishEvent(classChange([] as Set, [new ClassChange(introspection, ClassChange.Kind.MODIFIED)], ReloadStrategy.RESTART))

        then: 'the lookup kept on the class is forgotten too'
        !enumLookup(WatchedGenre).is(rebuilt)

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

    void "a class change forgets the lookup of an imported enum, whose introspection another package names (#strategy)"() {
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
        context.publishEvent(classChange([] as Set, [new ClassChange(introspection, ClassChange.Kind.MODIFIED)], strategy))

        then: 'an enum of a library, imported by the application, outlives a restart, and with it the lookup kept on it'
        !enumLookup(WatchedImportedGenre).is(lookup)

        cleanup:
        context.close()

        where:
        strategy << [ReloadStrategy.RELOAD, ReloadStrategy.RESTART]
    }

    void "the lookup of an imported enum that the stopping context builds again after a restart is forgotten by the next registry"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        String introspection = BeanIntrospection.getIntrospection(WatchedImportedGenre).getClass().name
        // the next generation defines its own classes, so the enum, of the test's loader, outlives the restart
        ClassLoader next = new HidingLoader(WatchedImportedGenre.classLoader, 'NoSuchClass')

        when: 'the restart is announced, and the stopping application reads the enum again, as a shutdown hook may'
        context.publishEvent(new ClassChangeEvent(SerdeRegistryWatchSpec, [] as Set, next,
            [new ClassChange(introspection, ClassChange.Kind.MODIFIED)], ReloadStrategy.RESTART))
        GeneratedSerdeEnumUtil.enumValueOf(WatchedImportedGenre, 'DRAMA', null)
        Object rebuilt = enumLookup(WatchedImportedGenre)
        context.close()

        then: 'stopping leaves it'
        enumLookup(WatchedImportedGenre).is(rebuilt)

        when: 'the next context creates its registry, which any deserializer comes from, with no reloader of its own yet'
        ApplicationContext nextContext = ApplicationContext.run()
        nextContext.getBean(SerdeRegistry)

        then: 'the lookup the stopping context built is forgotten before the registry serves'
        !enumLookup(WatchedImportedGenre).is(rebuilt)

        cleanup:
        nextContext?.close()
    }

    void "a restart forgets the lookup of an imported enum whose import the application took out"() {
        given:
        ApplicationContext context = ApplicationContext.builder()
            .properties('micronaut.dev.enabled': true)
            .beanDependencyTrackingEnabled(true)
            .start()
        String introspection = BeanIntrospection.getIntrospection(WatchedImportedGenre).getClass().name
        ClassLoader retired = WatchedImportedGenre.classLoader
        ClassLoader next = new HidingLoader(retired, WatchedImports.package.name + '.')

        when: 'the next generation no longer has the introspection, while the enum, as of a library, stays'
        GeneratedSerdeEnumUtil.enumValueOf(WatchedImportedGenre, 'DRAMA', null)
        Object lookup = enumLookup(WatchedImportedGenre)
        context.publishEvent(new ClassChangeEvent(SerdeRegistryWatchSpec, [retired] as Set, next,
            [new ClassChange(introspection, ClassChange.Kind.REMOVED)], ReloadStrategy.RESTART))

        then: 'the introspection is found in the retired generation, and the lookup kept on the enum is forgotten'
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
     * Defines the classes whose name holds a marker itself, from the bytes a source loader has, as the loader of a
     * new generation does, and leaves every other class to the parent.
     */
    static class ChildFirstLoader extends ClassLoader {

        private final ClassLoader source
        private final String marker

        ChildFirstLoader(ClassLoader parent, String marker) {
            this(parent, parent, marker)
        }

        ChildFirstLoader(ClassLoader parent, ClassLoader source, String marker) {
            super(parent)
            this.source = source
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
                    byte[] bytes = source.getResourceAsStream(name.replace('.', '/') + '.class').withCloseable { it.readAllBytes() }
                    loaded = defineClass(name, bytes, 0, bytes.length)
                }
                return loaded
            }
        }
    }

    /**
     * Sees every class of its parent but those whose name holds a marker, as the loader of a reloading thread that
     * does not see the application's classes.
     */
    static class HidingLoader extends ClassLoader {

        private final String marker

        HidingLoader(ClassLoader parent, String marker) {
            super(parent)
            this.marker = marker
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.contains(marker)) {
                throw new ClassNotFoundException(name)
            }
            return super.loadClass(name, resolve)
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
