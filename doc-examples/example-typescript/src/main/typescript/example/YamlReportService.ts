import type { ObjectMapper } from "java:io.micronaut.serde";
import { YamlObjectMapper } from "java:io.micronaut.serde.yaml";
import { Named, Singleton } from "java:jakarta.inject";

@Singleton
export class YamlReportService {

    constructor(@Named(YamlObjectMapper.YAML) private readonly mapper: ObjectMapper) {
    }

    yamlMapper(): ObjectMapper {
        return this.mapper;
    }
}
