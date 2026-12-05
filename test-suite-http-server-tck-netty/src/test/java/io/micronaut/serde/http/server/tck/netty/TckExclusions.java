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

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.lang.reflect.Method;
import java.util.Map;

/**
 * Disables the test methods of the TCK that serialization cannot pass, with the reason. A suite can only exclude
 * whole classes; this condition, registered by the service loader, excludes single methods.
 */
public final class TckExclusions implements ExecutionCondition {

    private static final String NOT_INTROSPECTED = "the TCK reads or writes a type that is neither @Serdeable nor @Introspected, which serialization cannot support without reflection";

    private static final Map<String, String> EXCLUDED = Map.of(
        "io.micronaut.http.server.tck.tests.routing.HandlerRouteResponseTypeTest#theResponseTypeIsNegotiated", NOT_INTROSPECTED,
        "io.micronaut.http.server.tck.tests.routing.HandlerRouteResponseTypeTest#theStatusAndTheHeadersOfTheResponseApply", NOT_INTROSPECTED,
        "io.micronaut.http.server.tck.tests.routing.HandlerRouteTypedLocatorTest#theHandlersOfATypedTableReceiveTheTarget", NOT_INTROSPECTED,
        "io.micronaut.http.server.tck.tests.body.AsyncRequestBodyTest#anElementThatDoesNotDecodeIsABadRequest",
        "core answers a checked failure to decode an element of a streamed body, which it wraps in a CodecException, with 500; "
            + "Jackson Databind gets 400 only because its exceptions are unchecked"
    );

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        Class<?> testClass = context.getTestClass().orElse(null);
        Method method = context.getTestMethod().orElse(null);
        if (testClass == null || method == null) {
            return ConditionEvaluationResult.enabled(null);
        }
        String reason = EXCLUDED.get(testClass.getName() + "#" + method.getName());
        return reason == null ? ConditionEvaluationResult.enabled(null) : ConditionEvaluationResult.disabled(reason);
    }
}
