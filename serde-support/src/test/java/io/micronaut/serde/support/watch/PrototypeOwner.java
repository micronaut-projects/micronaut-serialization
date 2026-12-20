package io.micronaut.serde.support.watch;

import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

/**
 * A singleton that received a prototype holding a mapper through a provider, and owns it.
 */
@Singleton
@Requires(property = "serde.watch.prototype", value = "true")
public class PrototypeOwner {

    private final PrototypeCloneHolder holder;

    public PrototypeOwner(PrototypeCloneHolder holder) {
        this.holder = holder;
    }

    public PrototypeCloneHolder getHolder() {
        return holder;
    }
}
