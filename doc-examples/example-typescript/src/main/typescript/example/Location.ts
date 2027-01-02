import { Serdeable } from "java:io.micronaut.serde.annotation";
import { Feature } from "./Feature";
import { Point } from "./Point";

@Serdeable
export class Location {
    constructor(readonly features: Map<Feature, Point>) {
    }
}
