package io.micronaut.serde.support.watch;

import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Prototype;
import io.micronaut.context.annotation.Requires;
import io.micronaut.serde.ObjectMapper;

/**
 * A prototype that keeps the clone it made from the mapper it resolved through a provider; it belongs to the
 * {@link PrototypeOwner} that received it.
 */
@Prototype
@Requires(property = "serde.watch.prototype", value = "true")
public class PrototypeCloneHolder {

    private final BeanProvider<ObjectMapper> mapperProvider;
    private ObjectMapper clone;

    public PrototypeCloneHolder(BeanProvider<ObjectMapper> mapperProvider) {
        this.mapperProvider = mapperProvider;
    }

    public synchronized ObjectMapper getClone() {
        if (clone == null) {
            clone = mapperProvider.get().cloneWithConfiguration(null, null, null);
        }
        return clone;
    }
}
