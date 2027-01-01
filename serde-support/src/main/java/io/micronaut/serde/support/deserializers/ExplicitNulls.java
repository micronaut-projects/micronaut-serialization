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

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.beans.BeanIntrospection;

/**
 * Hides {@link BeanIntrospection#FORCE_NULL} among the constructor arguments from the callbacks that receive them.
 */
@Internal
final class ExplicitNulls {

    private ExplicitNulls() {
    }

    /**
     * Calls the callback with {@code null} for each explicit {@code null}, which is restored afterward unless the
     * callback has set the argument.
     *
     * @param callback      The callback
     * @param introspection The introspection to instantiate
     * @param arguments     The constructor arguments
     */
    static void preInstantiate(SerdeDeserializationPreInstantiateCallback callback,
                               BeanIntrospection<?> introspection,
                               Object[] arguments) {
        boolean[] explicitNulls = null;
        for (int i = 0; i < arguments.length; i++) {
            if (arguments[i] == BeanIntrospection.FORCE_NULL) {
                if (explicitNulls == null) {
                    explicitNulls = new boolean[arguments.length];
                }
                explicitNulls[i] = true;
                arguments[i] = null;
            }
        }
        callback.preInstantiate(introspection, arguments);
        if (explicitNulls != null) {
            for (int i = 0; i < arguments.length; i++) {
                if (explicitNulls[i] && arguments[i] == null) {
                    arguments[i] = BeanIntrospection.FORCE_NULL;
                }
            }
        }
    }
}
