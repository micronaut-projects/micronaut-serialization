import type { ObjectMapper } from "java:io.micronaut.serde";
import { PropertiesMapper } from "java:io.micronaut.serde.properties";
import { Named, Singleton } from "java:jakarta.inject";

@Singleton
export class PropertiesBookService {

    constructor(@Named(PropertiesMapper.NAME) private readonly mapper: ObjectMapper) {
    }

    propertiesMapper(): ObjectMapper {
        return this.mapper;
    }
}
