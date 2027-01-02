import { ApplicationContext } from "java:io.micronaut.context";
import { ToonMapper } from "java:io.micronaut.serde.toon";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { ToonBook } from "./ToonBook";
import { ToonLibrary } from "./ToonLibrary";

@MicronautTest({ startApplication: false })
export class ToonQuickStartTest {

    @Test
    testWriteAndReadToon(): void {
        const context = ApplicationContext.run();
        try {
            const toonMapper = context.getBean(ToonMapper);
            const library = new ToonLibrary("City Library", [
                new ToonBook("The Stand", ["Stephen King"]),
                new ToonBook("VALIS", ["Philip K. Dick"])
            ]);

            const toon = toonMapper.writeValueAsString(library);

            Assertions.assertEquals([
                "name: City Library",
                "books[2]:",
                "  - title: The Stand",
                "    authors[1]: Stephen King",
                "  - title: VALIS",
                "    authors[1]: Philip K. Dick"
            ].join("\n"), toon);
            Assertions.assertEquals("VALIS", toonMapper.readValue(toon, ToonLibrary)!.books[1]!.title);
        } finally {
            context.close();
        }
    }
}
