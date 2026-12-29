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
package io.micronaut.serde.csv.jackson

import io.micronaut.json.JsonMapper
import io.micronaut.serde.csv.CsvBeanPerson
import io.micronaut.serde.csv.CsvClassInlineProperty
import io.micronaut.test.extensions.spock.annotation.MicronautTest
import jakarta.inject.Inject
import spock.lang.Specification

/**
 * CSV annotations describe how a type maps to columns. They must not change how another format
 * serializes the same type.
 */
@MicronautTest
class JacksonCsvAnnotationLeakSpec extends Specification {

    @Inject
    JsonMapper jsonMapper

    void "csv annotations do not change the json representation"() {
        given:
        def value = new CsvClassInlineProperty("1", new CsvBeanPerson("Alice", 30))

        when:
        def json = jsonMapper.writeValueAsString(value)
        def read = jsonMapper.readValue(json, CsvClassInlineProperty)

        then:
        json == '{"id":"1","person":{"name":"Alice","age":30}}'
        read.id == "1"
        read.person.name == "Alice"
        read.person.age == 30
    }
}
