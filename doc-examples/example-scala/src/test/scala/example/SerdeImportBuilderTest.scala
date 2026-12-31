package example

import com.oracle.bmc.aidocument.model.{AnalyzeDocumentResult, DocumentMetadata, Page}
import io.micronaut.serde.ObjectMapper
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@MicronautTest
class SerdeImportBuilderTest(mapper: ObjectMapper):

  @Test
  def testImportedSerializers(): Unit =
    val input = AnalyzeDocumentResult.builder()
      .documentClassificationModelVersion("1.0")
      .documentMetadata(DocumentMetadata.builder().pageCount(300).build())
      .pages(java.util.List.of(Page.builder().pageNumber(10).build()))
      .build()
    val result = mapper.writeValueAsString(input)

    val read = mapper.readValue(result, classOf[AnalyzeDocumentResult])
    assertEquals(input, read)
    assertEquals(input.getDocumentClassificationModelVersion, read.getDocumentClassificationModelVersion)
