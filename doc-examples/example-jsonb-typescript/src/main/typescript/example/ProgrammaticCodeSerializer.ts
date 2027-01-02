import { JsonbSerializer, SerializationContext } from "java:jakarta.json.bind.serializer";
import { JsonGenerator } from "java:jakarta.json.stream";
import { ProgrammaticCode } from "./ProgrammaticCode";

export class ProgrammaticCodeSerializer implements JsonbSerializer<ProgrammaticCode> {

    serialize(obj: ProgrammaticCode, generator: JsonGenerator, ctx: SerializationContext): void {
        generator.write(`code:${obj.value}`);
    }
}
