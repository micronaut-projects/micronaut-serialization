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
package io.micronaut.serde.jackson

import spock.lang.IgnoreIf
import spock.lang.Unroll

import java.time.OffsetTime
import java.time.ZoneOffset

/**
 * How the format features of a property and of a bean reach what they hold: a value written by its run-time type,
 * and a bean.
 */
abstract class BeanFeaturesSpec extends JsonCompileSpec {

    private static final String SORTED = '@JsonFormat(with = JsonFormat.Feature.WRITE_SORTED_MAP_ENTRIES)'

    /**
     * Whether a format feature set on a class applies to the properties of the class. Jackson Databind applies
     * to a property only what the property sets.
     */
    protected boolean supportsClassLevelJsonFormatPropagation() {
        true
    }

    /**
     * Whether the features in effect for a property also apply to the properties of the bean it holds. Jackson
     * Databind applies them to the value of the property and to the elements of a collection, not to the properties
     * of a bean.
     */
    protected boolean appliesFeaturesToHeldBeans() {
        true
    }

    /**
     * @return The configuration that keeps the serializers of a bean between documents
     */
    protected Map<String, Object> runtimeSerializersConfig() {
        ['micronaut.serde.serialization.disable-generated-serializer': true]
    }

    private static String source(String classAnnotation, String propertyAnnotation) {
        """
package test;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.micronaut.serde.annotation.Serdeable;
import java.util.List;
import java.util.Map;

@Serdeable
$classAnnotation
record Sorted($propertyAnnotation Map<String, Integer> typed,
              $propertyAnnotation Object any,
              $propertyAnnotation List<Object> anyList,
              $propertyAnnotation Map<String, Object> anyMap,
              $propertyAnnotation Holder holder,
              $propertyAnnotation List<Holder> holders) {
}

@Serdeable
record Holder(Map<String, Integer> map) {
}
"""
    }

    private static Map<String, Integer> unsorted() {
        Map<String, Integer> map = new LinkedHashMap<>()
        map.put('b', 1)
        map.put('a', 2)
        map
    }

    private static final String SORTED_VALUES = '"typed":{"a":2,"b":1},"any":{"a":2,"b":1},"anyList":[{"a":2,"b":1}],' +
        '"anyMap":{"c":{"a":2,"b":1}}'

    private String heldMap() {
        appliesFeaturesToHeldBeans() ? '{"map":{"a":2,"b":1}}' : '{"map":{"b":1,"a":2}}'
    }

    void "the features of a property apply to a value that is written by its run-time type"() {
        given:
        def context = buildContext('test.Sorted', source('', SORTED), true, [:])
        def bean = newInstance(context, 'test.Sorted', [unsorted(), unsorted(), [unsorted()], [c: unsorted()], null, null] as Object[])

        expect: 'the same for the property of the declared type and for the values found by their run-time type'
        writeJson(jsonMapper, bean) == '{' + SORTED_VALUES + '}'

        cleanup:
        context.close()
    }

    @IgnoreIf(
        reason = "Jackson Databind does not apply a class-level @JsonFormat to the properties of the class",
        value = { !instance.supportsClassLevelJsonFormatPropagation() }
    )
    void "the features of a bean apply to a value that is written by its run-time type"() {
        given:
        def context = buildContext('test.Sorted', source(SORTED, ''), true, [:])
        def bean = newInstance(context, 'test.Sorted', [unsorted(), unsorted(), [unsorted()], [c: unsorted()], null, null] as Object[])

        expect: 'what the same feature writes when each property sets it'
        writeJson(jsonMapper, bean) == '{' + SORTED_VALUES + '}'

        cleanup:
        context.close()
    }

    @Unroll
    void "a bean that a property with a feature holds is written the same whichever is written first, #first"() {
        given: 'serializers of a bean that are kept between documents'
        def context = buildContext('test.Sorted', source('', SORTED), true, runtimeSerializersConfig())
        def holder = newInstance(context, 'test.Holder', [unsorted()] as Object[])
        def bean = newInstance(context, 'test.Sorted', [null, null, null, null, holder, [holder]] as Object[])
        String held = '{"holder":' + heldMap() + ',"holders":[' + heldMap() + ']}'
        String onItsOwn = '{"map":{"b":1,"a":2}}'

        expect: 'the bean on its own is written without the feature, before and after it is written as a held bean'
        if (first == 'the held bean') {
            assert writeJson(jsonMapper, holder) == onItsOwn
            assert writeJson(jsonMapper, bean) == held
        } else {
            assert writeJson(jsonMapper, bean) == held
            assert writeJson(jsonMapper, holder) == onItsOwn
        }
        writeJson(jsonMapper, bean) == held
        writeJson(jsonMapper, holder) == onItsOwn

        cleanup:
        context.close()

        where:
        first << ['the held bean', 'the bean that holds it']
    }

    @IgnoreIf(
        reason = "Jackson Databind does not apply a class-level @JsonFormat to the properties of the class",
        value = { !instance.supportsClassLevelJsonFormatPropagation() }
    )
    @Unroll
    void "a bean is written with the features of the bean that holds it, and without them on its own, when #first is written first"() {
        given: 'serializers of a bean that are kept between documents'
        def context = buildContext('test.Sorted', source(SORTED, ''), true, runtimeSerializersConfig())
        def holder = newInstance(context, 'test.Holder', [unsorted()] as Object[])
        def bean = newInstance(context, 'test.Sorted', [null, null, null, null, holder, null] as Object[])
        String held = '{"holder":{"map":{"a":2,"b":1}}}'
        String onItsOwn = '{"map":{"b":1,"a":2}}'

        expect:
        if (first == 'the held bean') {
            assert writeJson(jsonMapper, holder) == onItsOwn
            assert writeJson(jsonMapper, bean) == held
        } else {
            assert writeJson(jsonMapper, bean) == held
            assert writeJson(jsonMapper, holder) == onItsOwn
        }
        writeJson(jsonMapper, bean) == held
        writeJson(jsonMapper, holder) == onItsOwn

        cleanup:
        context.close()

        where:
        first << ['the held bean', 'the bean that holds it']
    }

    @IgnoreIf(
        reason = "Jackson Databind does not apply a class-level @JsonFormat to the properties of the class",
        value = { !instance.supportsClassLevelJsonFormatPropagation() }
    )
    @Unroll
    void "a feature that a bean #sets reaches an array-shaped OffsetTime that it declares or holds, with #serializers"() {
        given: 'a document that writes the fraction of a second the other way'
        def context = buildContext('test.Times', """
package test;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.micronaut.serde.annotation.Serdeable;
import java.time.OffsetTime;
import java.util.List;

@Serdeable
@JsonFormat($feature = JsonFormat.Feature.WRITE_DATE_TIMESTAMPS_AS_NANOSECONDS)
record Times(@JsonFormat(shape = JsonFormat.Shape.ARRAY) OffsetTime declared,
             @JsonFormat(shape = JsonFormat.Shape.ARRAY) Object held,
             @JsonFormat(shape = JsonFormat.Shape.ARRAY) List<Object> list) {
}
""", true, configuration + ['micronaut.serde.serialization.write-date-timestamps-as-nanoseconds': documentWritesNanoseconds])
        def time = OffsetTime.of(1, 2, 3, 123_000_000, ZoneOffset.UTC)

        expect: 'the feature of the bean, for the property of the declared type and for the values written by their run-time type'
        writeJson(jsonMapper, newInstance(context, 'test.Times', [time, time, [time]] as Object[])) ==
            """{"declared":[1,2,3,$fraction,"Z"],"held":[1,2,3,$fraction,"Z"],"list":[[1,2,3,$fraction,"Z"]]}"""

        cleanup:
        context.close()

        where:
        feature   | documentWritesNanoseconds | fraction    | configuration
        'without' | true                      | '123'       | [:]
        'with'    | false                     | '123000000' | [:]
        'without' | true                      | '123'       | runtimeSerializersConfig()
        'with'    | false                     | '123000000' | runtimeSerializersConfig()

        sets = feature == 'with' ? 'enables' : 'disables'
        serializers = configuration ? 'the runtime serializers' : 'the generated serializers on'
    }
}
