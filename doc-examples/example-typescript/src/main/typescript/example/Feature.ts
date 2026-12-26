import { Introspected } from "java:io.micronaut.core.annotation";
import type { ConversionContext } from "java:io.micronaut.core.convert";
import { TypeConverter } from "java:io.micronaut.core.convert";
import { Singleton } from "java:jakarta.inject";
import { Optional } from "java:java.util";
import type { JavaClassOf, JavaOptional } from "micronaut";

@Introspected
export class Feature {
    constructor(readonly name: string) {
    }

    toString(): string { // <1>
        return this.name;
    }
}

@Singleton
export class FeatureConverter implements TypeConverter.Required<string, Feature> { // <2>

    convert(object: string, targetType: JavaClassOf<Feature>, context: ConversionContext): JavaOptional<Feature> {
        return Optional.of(new Feature(object));
    }
}
