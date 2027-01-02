import { SerdeImport } from "java:io.micronaut.serde.annotation";
import { Product } from "./Product";
import { ProductMixin } from "./ProductMixin";

@SerdeImport({
    value: Product,
    mixin: ProductMixin
}) // <1>
export class Application {
}
