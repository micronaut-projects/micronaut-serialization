import { ObjectMapper } from "java:io.micronaut.serde";
import { MicronautTest } from "java:io.micronaut.test.extensions.junit5.annotation";
import { Assertions, Test } from "java:org.junit.jupiter.api";
import { Product } from "./Product";

@MicronautTest
export class ProductTest {

    @Test
    testSerDeser(objectMapper: ObjectMapper): void {
        const result = objectMapper.writeValueAsString(new Product("Apple", 10));

        Assertions.assertEquals('{"p_name":"Apple","p_quantity":10}', result);

        const product = objectMapper.readValue(result, Product)!;

        Assertions.assertEquals("Apple", product.name);
    }
}
