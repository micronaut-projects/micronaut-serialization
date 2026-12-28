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
package io.micronaut.serde.http.server.tck.netty;

import io.micronaut.http.server.tck.tests.routing.HandlerRouteResponseTypeTest;
import io.micronaut.http.server.tck.tests.routing.HandlerRouteTypedLocatorTest;
import io.micronaut.serde.annotation.SerdeImport;

/**
 * Imports the types of the TCK that are neither {@code @Serdeable} nor {@code @Introspected}, so that serialization
 * reads and writes them with generated introspections instead of reflection.
 */
@SerdeImport(HandlerRouteResponseTypeTest.Foo.class)
@SerdeImport(HandlerRouteTypedLocatorTest.Item.class)
final class TckSerdeImports {
    private TckSerdeImports() {
    }
}
