import { JsonProperty } from "java:com.fasterxml.jackson.annotation";
import { Introspected } from "java:io.micronaut.core.annotation";
import { Serdeable } from "java:io.micronaut.serde.annotation";

@Serdeable
@Introspected({ builder: Introspected.IntrospectionBuilder({ builderClass: ReleaseRequestBuilder }) })
export class ReleaseRequest {
    constructor(
        @JsonProperty({ required: true }) // <1>
        readonly service: string,

        @JsonProperty({ defaultValue: "platform" }) // <2>
        readonly owner: string,

        readonly notes: string | null // <3>
    ) {
    }
}

export class ReleaseRequestBuilder {
    #service!: string;
    #owner!: string;
    #notes: string | null = null;

    service(service: string): ReleaseRequestBuilder {
        this.#service = service;
        return this;
    }

    owner(owner: string): ReleaseRequestBuilder {
        this.#owner = owner;
        return this;
    }

    notes(notes: string): ReleaseRequestBuilder {
        this.#notes = notes;
        return this;
    }

    build(): ReleaseRequest {
        return new ReleaseRequest(this.#service, this.#owner, this.#notes);
    }
}
