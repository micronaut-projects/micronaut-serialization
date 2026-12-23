package example

import com.fasterxml.jackson.annotation.JsonRootName
import io.micronaut.serde.annotation.Serdeable
import tools.jackson.dataformat.xml.annotation.{JacksonXmlElementWrapper, JacksonXmlProperty}

@Serdeable // <1>
@JsonRootName("book") // <2>
case class Book(
    @JacksonXmlProperty(isAttribute = true, localName = "isbn") // <3>
    isbn: String,
    @JacksonXmlProperty(localName = "title") // <4>
    title: String,
    @JacksonXmlElementWrapper(localName = "authors") // <5>
    @JacksonXmlProperty(localName = "author") // <6>
    authors: List[String]
)
