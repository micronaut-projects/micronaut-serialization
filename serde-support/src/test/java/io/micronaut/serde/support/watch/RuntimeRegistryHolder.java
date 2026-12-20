package io.micronaut.serde.support.watch;

import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Requires;
import io.micronaut.serde.SerdeRegistry;
import jakarta.inject.Named;
import jakarta.inject.Singleton;

/**
 * Holds, through a provider, a registry registered at runtime under the name {@code runtime}.
 */
@Singleton
@Requires(property = "serde.watch.runtime-registry", value = "true")
public class RuntimeRegistryHolder {

    private final BeanProvider<SerdeRegistry> provider;
    private SerdeRegistry registry;

    public RuntimeRegistryHolder(@Named("runtime") BeanProvider<SerdeRegistry> provider) {
        this.provider = provider;
    }

    public synchronized SerdeRegistry getRegistry() {
        if (registry == null) {
            registry = provider.get();
        }
        return registry;
    }
}
