import { ObjectMapper } from "java:io.micronaut.serde";
import { ToonMapper } from "java:io.micronaut.serde.toon";
import { Named, Singleton } from "java:jakarta.inject";

@Singleton
export class ToonReportService {

    constructor(@Named(ToonMapper.NAME) private readonly mapper: ObjectMapper) {
    }

    toonMapper(): ObjectMapper {
        return this.mapper;
    }
}
