import { Requires } from "java:io.micronaut.context.annotation";
import { Priority } from "java:jakarta.annotation";
import { Singleton } from "java:jakarta.inject";
import { JsonbSerializer, SerializationContext } from "java:jakarta.json.bind.serializer";
import { JsonGenerator } from "java:jakarta.json.stream";
import { Color } from "./Color";

@Singleton
@Requires({ property: "spec.name", value: "jsonb-extension-beans" })
@Priority(20)
export class LowerPriorityColorSerializer implements JsonbSerializer<Color> {

    serialize(obj: Color, generator: JsonGenerator, ctx: SerializationContext): void {
        generator.write(`fallback-${obj.value}`);
    }
}
