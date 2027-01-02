import { Introspected } from "java:io.micronaut.core.annotation";
import type { int } from "micronaut";

@Introspected
export class Product {
    constructor(readonly name: string, readonly quantity: int) {
    }
}
