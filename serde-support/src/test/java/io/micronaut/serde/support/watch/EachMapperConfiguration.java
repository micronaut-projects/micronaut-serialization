package io.micronaut.serde.support.watch;

import io.micronaut.context.annotation.EachProperty;
import io.micronaut.context.annotation.Parameter;

/**
 * Configures one {@link EachMapper} per name.
 */
@EachProperty("serde.watch.each")
public class EachMapperConfiguration {

    private final String name;

    public EachMapperConfiguration(@Parameter String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }
}
