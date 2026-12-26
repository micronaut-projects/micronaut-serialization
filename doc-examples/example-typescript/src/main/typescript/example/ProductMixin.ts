import { JsonProperty } from "java:com.fasterxml.jackson.annotation";
import { Introspected } from "java:io.micronaut.core.annotation";
import type { int } from "micronaut";

@Introspected
export abstract class ProductMixin {
    @JsonProperty("p_name")
    readonly name!: string;

    @JsonProperty("p_quantity")
    readonly quantity!: int;
}
