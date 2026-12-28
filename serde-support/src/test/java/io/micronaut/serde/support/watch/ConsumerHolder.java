package io.micronaut.serde.support.watch;

import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Requires;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;

/**
 * Holds the mapper through a provider, and keeps the {@link SupplierHolder} it resolves through another as it is
 * created: recreated before the supplier, it would keep the supplier that the supplier's recreation retires.
 */
@Singleton
@Requires(property = "serde.watch.ordered", value = "true")
public class ConsumerHolder {

    private final BeanProvider<ObjectMapper> mapperProvider;
    private final SupplierHolder supplier;

    public ConsumerHolder(BeanProvider<ObjectMapper> mapperProvider, BeanProvider<SupplierHolder> supplierProvider) {
        this.mapperProvider = mapperProvider;
        this.supplier = supplierProvider.get();
    }

    public ObjectMapper getMapper() {
        return mapperProvider.get();
    }

    public SupplierHolder getSupplier() {
        return supplier;
    }
}
