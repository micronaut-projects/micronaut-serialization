package example

import com.fasterxml.jackson.annotation.JsonUnwrapped
import io.micronaut.serde.annotation.Serdeable

@Serdeable
data class NullableDefaults(
    val text: String? = "default",
    val number: Int? = 42,
    val items: List<String>? = listOf("a"),
    val nonNullText: String = "non null",
    val nonNullNumber: Int = 5
)

// The mutable property has the general object deserializer read this type
@Serdeable
data class NullableDefaultsWithProperty(
    val text: String? = "default",
    val nonNullText: String = "non null"
) {
    var other: String? = "other"
}

// The constructor parameter is not a property, so nothing tells that it does not accept null
@Serdeable
class ParameterDefault(text: String = "default") {
    val length: Int = text.length
}

@Serdeable
data class UnwrappedDefaults(
    val name: String,
    @field:JsonUnwrapped
    val nested: NestedDefaults?
)

@Serdeable
data class NestedDefaults(
    val first: String? = "first",
    val second: String? = "second"
)
