import { Requires } from "java:io.micronaut.context.annotation";
import { Priority } from "java:jakarta.annotation";
import { Singleton } from "java:jakarta.inject";
import { DeserializationContext, JsonbDeserializer } from "java:jakarta.json.bind.serializer";
import { JsonParser } from "java:jakarta.json.stream";
import { Type } from "java:java.lang.reflect";
import { Color } from "./Color";

@Singleton
@Requires({ property: "spec.name", value: "jsonb-extension-beans" })
@Priority(10)
export class ColorDeserializer implements JsonbDeserializer<Color> {

    deserialize(parser: JsonParser, ctx: DeserializationContext, rtType: Type): Color {
        while (parser.hasNext()) {
            if (parser.next() === JsonParser.Event.VALUE_STRING) {
                return new Color(parser.getString().substring(1));
            }
        }
        throw new TypeError("Expected a JSON string");
    }
}
