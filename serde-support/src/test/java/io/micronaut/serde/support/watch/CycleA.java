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
package io.micronaut.serde.support.watch;

import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Requires;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

/**
 * Holds the mapper through a provider, and keeps the other bean of a cycle it resolves from a provider as it is created.
 */
@Singleton
@Requires(property = "serde.watch.cycle", value = "true")
public class CycleA {

    private final BeanProvider<ObjectMapper> mapperProvider;
    private final CycleB other;

    public CycleA(BeanProvider<ObjectMapper> mapperProvider, BeanProvider<CycleB> otherProvider) {
        this.mapperProvider = mapperProvider;
        this.other = otherProvider.get();
    }

    public ObjectMapper getMapper() {
        return mapperProvider.get();
    }

    public CycleB getOther() {
        return other;
    }
}
