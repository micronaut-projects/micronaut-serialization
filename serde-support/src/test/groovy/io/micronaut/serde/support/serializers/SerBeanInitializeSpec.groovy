package io.micronaut.serde.support.serializers

import io.micronaut.core.beans.BeanIntrospection
import io.micronaut.core.type.Argument
import io.micronaut.serde.SerdeIntrospections
import io.micronaut.serde.SerdeRegistry
import io.micronaut.serde.config.DeserializationConfiguration
import io.micronaut.serde.config.SerializationConfiguration
import io.micronaut.serde.support.MyRecord
import io.micronaut.serde.support.deserializers.DeserBean
import io.micronaut.serde.support.deserializers.ObjectDeserializer
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock

@MicronautTest
class SerBeanInitializeSpec extends Specification {

    @Inject
    SerdeRegistry serdeRegistry

    @Inject
    SerdeIntrospections introspections

    @Inject
    ObjectDeserializer objectDeserializer

    @Inject
    SerializationConfiguration serializationConfiguration

    @Inject
    DeserializationConfiguration deserializationConfiguration

    void "initialize on an initialized SerBean does not query bean annotation metadata"() {
        given:
        def counter = new AtomicInteger()
        def type = Argument.of(MyRecord)
        def counting = countingIntrospection(introspections.getSerializableIntrospection(type), counter)
        def countingIntrospections = Stub(SerdeIntrospections) {
            getSerializableIntrospection(_) >> counting
        }
        def context = serdeRegistry.newEncoderContext(Object)
        def lock = new ReentrantLock()
        def serBean = new SerBean<MyRecord>(type, countingIntrospections, context, null, serializationConfiguration, null)
        serBean.initialize(lock, context)

        when:
        counter.set(0)
        serBean.initialize(lock, context)
        serBean.initialize(lock, context)

        then:
        counter.get() == 0
    }

    void "initialize on an initialized DeserBean does not query bean annotation metadata"() {
        given:
        def counter = new AtomicInteger()
        def type = Argument.of(MyRecord)
        BeanIntrospection<MyRecord> counting = countingIntrospection(introspections.getDeserializableIntrospection(type), counter)
        def context = serdeRegistry.newDecoderContext(Object)
        def lock = new ReentrantLock()
        def deserBean = new DeserBean<MyRecord>(deserializationConfiguration, [:], counting, context, objectDeserializer, null)
        deserBean.initialize(lock, context)

        when:
        counter.set(0)
        deserBean.initialize(lock, context)
        deserBean.initialize(lock, context)

        then:
        counter.get() == 0
    }

    void "SerBean recovers after a setup exception before initialization finishes"() {
        given:
        def type = Argument.of(MyRecord)
        def delegate = serdeRegistry.newEncoderContext(Object)
        def attempts = new AtomicInteger()
        def flakyContext = (io.micronaut.serde.Serializer.EncoderContext) Proxy.newProxyInstance(
            SerBeanInitializeSpec.classLoader,
            [io.micronaut.serde.Serializer.EncoderContext] as Class[],
            { proxy, method, args ->
                if (method.name == 'withFeatures' && attempts.incrementAndGet() == 1) {
                    throw new IllegalStateException('transient encoder feature setup failure')
                }
                method.invoke(delegate, args)
            } as InvocationHandler
        )
        def lock = new ReentrantLock()
        def serBean = new SerBean<MyRecord>(type, introspections, delegate, null, serializationConfiguration, null)

        when:
        serBean.initialize(lock, flakyContext)

        then:
        def ex = thrown(IllegalStateException)
        ex.message == 'transient encoder feature setup failure'
        !serBean.isInitialized()

        when:
        serBean.initialize(lock, delegate)

        then:
        serBean.isInitialized()
        serBean.writeProperties.every { it.serializer != null }
    }

    void "DeserBean recovers after a setup exception before initialization finishes"() {
        given:
        def type = Argument.of(MyRecord)
        def delegate = serdeRegistry.newDecoderContext(Object)
        def attempts = new AtomicInteger()
        def flakyContext = (io.micronaut.serde.Deserializer.DecoderContext) Proxy.newProxyInstance(
            SerBeanInitializeSpec.classLoader,
            [io.micronaut.serde.Deserializer.DecoderContext] as Class[],
            { proxy, method, args ->
                if (method.name == 'withFeatures' && attempts.incrementAndGet() == 1) {
                    throw new IllegalStateException('transient decoder feature setup failure')
                }
                method.invoke(delegate, args)
            } as InvocationHandler
        )
        def lock = new ReentrantLock()
        def deserBean = new DeserBean<MyRecord>(
            deserializationConfiguration,
            [:],
            introspections.getDeserializableIntrospection(type),
            delegate,
            objectDeserializer,
            null
        )

        when:
        deserBean.initialize(lock, flakyContext)

        then:
        def ex = thrown(IllegalStateException)
        ex.message == 'transient decoder feature setup failure'
        !deserBean.isInitialized()

        when:
        deserBean.initialize(lock, delegate)

        then:
        deserBean.isInitialized()
        deserBean.creatorParams.properties.every { it.deserializer != null }
    }

    private static <T> BeanIntrospection<T> countingIntrospection(BeanIntrospection<T> delegate, AtomicInteger counter) {
        (BeanIntrospection<T>) Proxy.newProxyInstance(
            SerBeanInitializeSpec.classLoader,
            [BeanIntrospection] as Class[],
            { proxy, method, args ->
                if (method.name == 'getAnnotationMetadata') {
                    counter.incrementAndGet()
                }
                method.invoke(delegate, args)
            } as InvocationHandler
        )
    }
}
