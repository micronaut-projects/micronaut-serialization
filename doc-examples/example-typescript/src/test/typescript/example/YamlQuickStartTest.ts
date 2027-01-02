import { ApplicationContext } from "java:io.micronaut.context";
import { Argument } from "java:io.micronaut.core.type";
import { YamlObjectMapper } from "java:io.micronaut.serde.yaml";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Object as JavaObject, String as JavaString } from "java:java.lang";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { YamlLibrary } from "./YamlLibrary";

const FEATURES = "micronaut.serde.format.yaml";

@MicronautTest({ startApplication: false })
export class YamlQuickStartTest {

    @Test
    testWriteAndReadYaml(): void {
        const context = ApplicationContext.run();
        try {
            const yamlMapper = context.getBean(YamlObjectMapper);
            const library = new YamlLibrary("City Library", ["The Stand", "VALIS"]);

            const yaml = yamlMapper.writeValueAsString(library);

            Assertions.assertEquals("name: City Library\nbooks:\n- The Stand\n- VALIS\n", yaml);
            const read = yamlMapper.readValue(yaml, YamlLibrary)!;
            Assertions.assertEquals("City Library", read.name);
            Assertions.assertEquals("The Stand,VALIS", [...read.books].join());
        } finally {
            context.close();
        }
    }

    @Test
    testReadFeatures(): void {
        Assertions.assertEquals("yes", readKey({}, "key: yes\n"));
        Assertions.assertEquals(true, readKey({ [`${FEATURES}.read-features.boolean-as-strings`]: false }, "key: yes\n"));

        Assertions.assertNull(readKey({}, "key:\n"));
        Assertions.assertEquals("", readKey({ [`${FEATURES}.read-features.empty-string-as-null`]: false }, "key:\n"));
    }

    @Test
    testScalarWriteFeatures(): void {
        Assertions.assertEquals('text: "hello world"\n', write(
            { [`${FEATURES}.write-features.minimize-quotes`]: false },
            { text: "hello world" }
        ));

        Assertions.assertEquals("text: |-\n  Hello\n  World\n", write({
            [`${FEATURES}.write-features.minimize-quotes`]: false,
            [`${FEATURES}.write-features.literal-block-style`]: true
        }, { text: "Hello\nWorld" }));

        const longText = "1234567890 ".repeat(9).trim();
        Assertions.assertEquals(`- "${longText}"\n`, write({
            [`${FEATURES}.write-features.minimize-quotes`]: false,
            [`${FEATURES}.write-features.split-lines`]: false
        }, [longText]));

        Assertions.assertEquals("value: NaN\n", write(
            { [`${FEATURES}.write-features.use-yaml-nonfinite-notation`]: false },
            { value: Number.NaN }
        ));
    }

    @Test
    testLayoutWriteFeatures(): void {
        Assertions.assertEquals("{values: [A, B]}\n", write(
            { [`${FEATURES}.write-features.write-style`]: "FLOW" },
            { values: ["A", "B"] }
        ));

        Assertions.assertEquals("outer:\n    key: value\n", write(
            { [`${FEATURES}.write-features.indent`]: 4 },
            { outer: { key: "value" } }
        ));

        Assertions.assertEquals("---\nkey: value\n...\n", write({
            [`${FEATURES}.write-features.explicit-start`]: true,
            [`${FEATURES}.write-features.explicit-end`]: true
        }, { key: "value" }));

        Assertions.assertEquals('---\n{\n  ? "key"\n  : "value",\n}\n', write(
            { [`${FEATURES}.write-features.canonical-output`]: true },
            { key: "value" }
        ));

        Assertions.assertEquals("values:\n - A\n - B\n", write(
            { [`${FEATURES}.write-features.indent-arrays`]: true },
            { values: ["A", "B"] }
        ));

        Assertions.assertEquals("values:\n  - A\n  - B\n", write(
            { [`${FEATURES}.write-features.indent-arrays-with-indicator`]: true },
            { values: ["A", "B"] }
        ));

        const longKey = "a".repeat(129);
        Assertions.assertEquals(`${longKey}: value\n`, write(
            { [`${FEATURES}.write-features.allow-long-keys`]: true },
            { [longKey]: "value" }
        ));
    }
}

function write(properties: Record<string, any>, value: any): string {
    const context = ApplicationContext.run(properties);
    try {
        return context.getBean(YamlObjectMapper).writeValueAsString(value);
    } finally {
        context.close();
    }
}

function readKey(properties: Record<string, any>, yaml: string): any {
    const context = ApplicationContext.run(properties);
    try {
        return context.getBean(YamlObjectMapper).readValue(yaml, Argument.mapOf(JavaString, JavaObject))!.get("key");
    } finally {
        context.close();
    }
}
