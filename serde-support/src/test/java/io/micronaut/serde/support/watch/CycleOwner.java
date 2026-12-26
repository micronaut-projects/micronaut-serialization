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

import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

/**
 * Receives a bean of a cycle of provider holders, and a prototype that looks up a consumer of this owner through a
 * provider.
 */
@Singleton
@Requires(property = "serde.watch.cycle-owner", value = "true")
public class CycleOwner {

    private final CycleA a;
    private final CycleOwnerPart part;

    public CycleOwner(CycleA a, CycleOwnerPart part) {
        this.a = a;
        this.part = part;
    }

    public CycleA getA() {
        return a;
    }

    public CycleOwnerPart getPart() {
        return part;
    }
}
