import { JsonRootName } from "java:com.fasterxml.jackson.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";
import { JacksonXmlElementWrapper, JacksonXmlProperty } from "java:tools.jackson.dataformat.xml.annotation";

@Serdeable // <1>
@JsonRootName("book") // <2>
export class Book {
    constructor(
        @JacksonXmlProperty({ isAttribute: true, localName: "isbn" }) // <3>
        readonly isbn: string,

        @JacksonXmlProperty({ localName: "title" }) // <4>
        readonly title: string,

        @JacksonXmlElementWrapper({ localName: "authors" }) // <5>
        @JacksonXmlProperty({ localName: "author" }) // <6>
        readonly authors: string[]
    ) {
    }
}
