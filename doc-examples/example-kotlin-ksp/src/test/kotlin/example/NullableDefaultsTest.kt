package example

import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Requires
import io.micronaut.core.beans.BeanIntrospection
import io.micronaut.core.type.Argument
import io.micronaut.json.JsonMapper
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import jakarta.inject.Singleton
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class NullableDefaultsTest(private val jsonMapper: JsonMapper) {

    @Test
    fun missingPropertiesTakeTheirDefaults() {
        assertEquals(NullableDefaults(), read<NullableDefaults>("{}"))
        assertEquals(NullableDefaultsWithProperty(), read<NullableDefaultsWithProperty>("{}"))
    }

    @Test
    fun explicitNullIsKeptForNullableParameters() {
        assertEquals(
            NullableDefaults(text = null, number = null, items = null),
            read<NullableDefaults>("""{"text": null, "number": null, "items": null}""")
        )
        assertEquals(NullableDefaults(text = null), read<NullableDefaults>("""{"text": null}"""))
        assertEquals(
            NullableDefaultsWithProperty(text = null),
            read<NullableDefaultsWithProperty>("""{"text": null}""")
        )
    }

    @Test
    fun explicitNullIsTheDefaultOfNonNullParameters() {
        assertEquals(NullableDefaults(), read<NullableDefaults>("""{"nonNullText": null, "nonNullNumber": null}"""))
        assertEquals(NullableDefaultsWithProperty(), read<NullableDefaultsWithProperty>("""{"nonNullText": null}"""))
        assertEquals(7, read<ParameterDefault>("""{"text": null}""").length)
        assertEquals("default", read<NullablePropertyOfNonNullParameter>("""{"text": null}""").text)
    }

    @Test
    fun unwrappedBeanKeepsExplicitNull() {
        assertEquals(
            UnwrappedDefaults("a", NestedDefaults(null, "b")),
            read<UnwrappedDefaults>("""{"name": "a", "first": null, "second": "b"}""")
        )
        assertEquals(
            UnwrappedDefaults("a", null),
            read<UnwrappedDefaults>("""{"name": "a", "first": null, "second": null}""")
        )
    }

    @Test
    fun genericParameterKeepsExplicitNull() {
        val type = Argument.of(GenericDefaults::class.java, String::class.java)
        assertEquals(GenericDefaults("x", "x"), jsonMapper.readValue("""{"fallback": "x"}""", type))
        assertEquals(GenericDefaults("x", null), jsonMapper.readValue("""{"fallback": "x", "value": null}""", type))
    }

    private inline fun <reified T : Any> read(json: String): T = jsonMapper.readValue(json, T::class.java)!!
}

@Property(name = "nullable-defaults.callback", value = "true")
@MicronautTest
class NullableDefaultsCallbackTest(
    private val jsonMapper: JsonMapper,
    private val callback: RecordingCallback
) {

    @Test
    fun callbackReceivesNullForExplicitNull() {
        assertEquals(
            NullableDefaults(text = null),
            jsonMapper.readValue("""{"text": null}""", NullableDefaults::class.java)
        )
        assertEquals(listOf(null, null, null, null, null), callback.arguments)

        assertEquals(
            NullableDefaultsWithProperty(text = null),
            jsonMapper.readValue("""{"text": null}""", NullableDefaultsWithProperty::class.java)
        )
        assertEquals(listOf(null, null), callback.arguments)
    }
}

@Requires(property = "nullable-defaults.callback", value = "true")
@Singleton
class RecordingCallback : SerdeDeserializationPreInstantiateCallback {
    var arguments: List<Any?> = emptyList()

    override fun preInstantiate(beanIntrospection: BeanIntrospection<*>, vararg arguments: Any) {
        this.arguments = listOf<Any?>(*arguments)
    }
}
