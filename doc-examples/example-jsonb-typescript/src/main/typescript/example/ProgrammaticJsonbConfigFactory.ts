import { Factory, Requires } from "java:io.micronaut.context.annotation";
import { Singleton } from "java:jakarta.inject";
import { JsonbConfig } from "java:jakarta.json.bind";
import { ProgrammaticCodeDeserializer } from "./ProgrammaticCodeDeserializer";
import { ProgrammaticCodeSerializer } from "./ProgrammaticCodeSerializer";

@Factory
@Requires({ property: "spec.name", value: "jsonb-programmatic-config" })
export class ProgrammaticJsonbConfigFactory {

    @Singleton
    jsonbConfig(): JsonbConfig {
        return new JsonbConfig()
            .withSerializers(new ProgrammaticCodeSerializer())
            .withDeserializers(new ProgrammaticCodeDeserializer());
    }
}
