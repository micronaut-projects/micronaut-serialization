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
package io.micronaut.serde.support.deserializers;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.micronaut.context.ApplicationContext;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.annotation.Serdeable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class ExplicitNullsTest {

    private static final BeanIntrospection<Outer> INTROSPECTION = BeanIntrospection.getIntrospection(Outer.class);

    @Test
    void callbackReceivesNullAndTheMarkerIsRestored() {
        Object[] arguments = {"a", BeanIntrospection.FORCE_NULL, null, BeanIntrospection.FORCE_NULL};

        ExplicitNulls.preInstantiate((introspection, values) -> {
            assertSame(INTROSPECTION, introspection);
            assertArrayEquals(new Object[] {"a", null, null, null}, values);
        }, INTROSPECTION, arguments);

        assertArrayEquals(
            new Object[] {"a", BeanIntrospection.FORCE_NULL, null, BeanIntrospection.FORCE_NULL}, arguments);
    }

    @Test
    void callbackCanReplaceAnExplicitNull() {
        Object[] arguments = {BeanIntrospection.FORCE_NULL, null};

        ExplicitNulls.preInstantiate((introspection, values) -> values[0] = "replaced", INTROSPECTION, arguments);

        assertArrayEquals(new Object[] {"replaced", null}, arguments);
    }

    @Test
    void callbackIsCalledForTypeWithUnwrappedParameter() throws Exception {
        List<Object[]> calls = new ArrayList<>();
        SerdeDeserializationPreInstantiateCallback callback = (introspection, values) -> {
            if (introspection.getBeanType() == Outer.class) {
                calls.add(values.clone());
            }
        };
        try (ApplicationContext context = ApplicationContext.builder().singletons(callback).start()) {
            Outer outer = context.getBean(ObjectMapper.class)
                .readValue("{\"name\": null, \"first\": \"b\"}", Outer.class);

            assertEquals(new Outer(null, new Inner("b")), outer);
            assertEquals(1, calls.size());
            assertArrayEquals(new Object[] {null, new Inner("b")}, calls.get(0));
        }
    }

    @Serdeable
    record Outer(@Nullable String name, @JsonUnwrapped Inner inner) {
    }

    @Serdeable
    record Inner(String first) {
    }
}
