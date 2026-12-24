import { PropertyFilter } from "java:io.micronaut.serde";
import type { Serializer } from "java:io.micronaut.serde";
import { Named, Singleton } from "java:jakarta.inject";
import { Person } from "./Person";

@Singleton
@Named("person-filter") // <1>
export class PersonFilter implements PropertyFilter {

    shouldInclude(encoderContext: Serializer.EncoderContext, propertySerializer: Serializer<any>,
                  bean: any, propertyName: string, propertyValue: any): boolean {
        if (bean instanceof Person) { // <2>
            if (propertyName === "name") {
                return bean.preferredName === null;
            } else if (propertyName === "preferredName") {
                return bean.preferredName !== null;
            }
        }
        return true;
    }
}
