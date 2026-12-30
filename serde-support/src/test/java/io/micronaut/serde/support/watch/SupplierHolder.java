package io.micronaut.serde.support.watch;

import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Requires;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

/**
 * Holds a clone of the mapper it resolved through a provider, and is itself held through a provider by
 * {@link ConsumerHolder}.
 */
@Singleton
@Requires(property = "serde.watch.ordered", value = "true")
public class SupplierHolder {

    private final BeanProvider<ObjectMapper> mapperProvider;
    private ObjectMapper clone;

    public SupplierHolder(BeanProvider<ObjectMapper> mapperProvider) {
        this.mapperProvider = mapperProvider;
    }

    public synchronized ObjectMapper getClone() {
        if (clone == null) {
            clone = mapperProvider.get().cloneWithConfiguration(null, null, null);
        }
        return clone;
    }
}
