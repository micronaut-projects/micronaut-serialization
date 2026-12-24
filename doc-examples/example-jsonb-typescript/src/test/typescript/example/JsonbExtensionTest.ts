import { ApplicationContext } from "java:io.micronaut.context";
import { JsonbConfiguration } from "java:io.micronaut.serde.jsonb";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Jsonb, JsonbException } from "java:jakarta.json.bind";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Color } from "./Color";
import { Miles } from "./Miles";
import { ProgrammaticCode } from "./ProgrammaticCode";

@MicronautTest({ startApplication: false })
export class JsonbExtensionTest {

    @Test
    jsonbExtensionBeansAreRegisteredInPriorityOrder(): void {
        const context = ApplicationContext.run({
            "spec.name": "jsonb-extension-beans",
            [JsonbConfiguration.REFLECTION]: JsonbConfiguration.Reflection.AUTO
        });
        try {
            const jsonb = context.getBean(Jsonb);

            Assertions.assertEquals('"#ff0000"', jsonb.toJson(new Color("ff0000")));
            Assertions.assertEquals("00ff00", jsonb.fromJson('"#00ff00"', Color).value);
            Assertions.assertEquals('"12 mi"', jsonb.toJson(new Miles(12)));
            Assertions.assertEquals(15, jsonb.fromJson('"15 mi"', Miles).value);
            Assertions.assertThrows(JsonbException, () => {
                jsonb.fromJson('"12.5 mi"', Miles);
            });
        } finally {
            context.close();
        }
    }

    @Test
    jsonbExtensionsCanBeRegisteredProgrammatically(): void {
        const context = ApplicationContext.run({
            "spec.name": "jsonb-programmatic-config",
            [JsonbConfiguration.REFLECTION]: JsonbConfiguration.Reflection.AUTO
        });
        try {
            const jsonb = context.getBean(Jsonb);

            Assertions.assertEquals('"code:A1"', jsonb.toJson(new ProgrammaticCode("A1")));
            Assertions.assertEquals("B2", jsonb.fromJson('"code:B2"', ProgrammaticCode).value);
        } finally {
            context.close();
        }
    }
}
