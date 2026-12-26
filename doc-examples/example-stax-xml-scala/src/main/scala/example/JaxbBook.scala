package example

import io.micronaut.core.annotation.NonNull
import jakarta.xml.bind.annotation.{XmlAttribute, XmlElement, XmlRootElement}

/** A JAXB-annotated XML book. */
@XmlRootElement(name = "book")
class JaxbBook:
  @XmlAttribute
  var isbn: String = null

  @XmlElement
  var title: String = null

  @NonNull
  @XmlElement(defaultValue = "Untitled", nillable = true)
  var subtitle: String = null

  @XmlElement(name = "author")
  var authors: List[String] = Nil
