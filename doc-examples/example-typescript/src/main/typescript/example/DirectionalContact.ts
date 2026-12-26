import { Serdeable } from "java:io.micronaut.serde.annotation";
import { SnakeCaseStrategy, UpperCamelCaseStrategy } from "java:io.micronaut.serde.config.naming";

@Serdeable.Serializable({ naming: SnakeCaseStrategy }) // <1>
@Serdeable.Deserializable({ naming: UpperCamelCaseStrategy }) // <2>
export class DirectionalContact {
    constructor(readonly firstName: string, readonly lastName: string) {
    }
}
