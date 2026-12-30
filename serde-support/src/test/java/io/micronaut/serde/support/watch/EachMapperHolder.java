package io.micronaut.serde.support.watch;

import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Named;
import jakarta.inject.Singleton;

/**
 * Holds the {@link EachMapper} named {@code a} that it resolved through a qualified provider.
 */
@Singleton
@Requires(property = "serde.watch.each-holder", value = "true")
public class EachMapperHolder {

    private final BeanProvider<EachMapper> provider;
    private EachMapper mapper;

    public EachMapperHolder(@Named("a") BeanProvider<EachMapper> provider) {
        this.provider = provider;
    }

    public synchronized EachMapper getMapper() {
        if (mapper == null) {
            mapper = provider.get();
        }
        return mapper;
    }
}
