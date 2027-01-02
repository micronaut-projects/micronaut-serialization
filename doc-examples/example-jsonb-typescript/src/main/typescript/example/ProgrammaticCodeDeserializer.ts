import { DeserializationContext, JsonbDeserializer } from "java:jakarta.json.bind.serializer";
import { JsonParser } from "java:jakarta.json.stream";
import { Type } from "java:java.lang.reflect";
import { ProgrammaticCode } from "./ProgrammaticCode";

export class ProgrammaticCodeDeserializer implements JsonbDeserializer<ProgrammaticCode> {

    deserialize(parser: JsonParser, ctx: DeserializationContext, rtType: Type): ProgrammaticCode {
        while (parser.hasNext()) {
            if (parser.next() === JsonParser.Event.VALUE_STRING) {
                return new ProgrammaticCode(parser.getString().substring(5));
            }
        }
        throw new TypeError("Expected a JSON string");
    }
}
