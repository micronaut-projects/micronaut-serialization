import { Requires } from "java:io.micronaut.context.annotation";
import { Priority } from "java:jakarta.annotation";
import { Singleton } from "java:jakarta.inject";
import { JsonbAdapter } from "java:jakarta.json.bind.adapter";
import { Integer } from "java:java.lang";
import { Miles } from "./Miles";

@Singleton
@Requires({ property: "spec.name", value: "jsonb-extension-beans" })
@Priority(10)
export class MilesAdapter implements JsonbAdapter<Miles, string> {

    adaptToJson(obj: Miles): string {
        return `${obj.value} mi`;
    }

    adaptFromJson(obj: string): Miles {
        return new Miles(Integer.parseInt(obj.replace(" mi", "")));
    }
}
