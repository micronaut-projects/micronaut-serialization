package io.micronaut.serde.support.watch;

import io.micronaut.context.annotation.EachBean;
import io.micronaut.serde.ObjectMapper;

/**
 * A mapper clone per configuration, which receives the mapper itself and is destroyed with it.
 */
@EachBean(EachMapperConfiguration.class)
public class EachMapper {

    private final ObjectMapper clone;

    public EachMapper(ObjectMapper mapper) {
        this.clone = mapper.cloneWithConfiguration(null, null, null);
    }

    public ObjectMapper getClone() {
        return clone;
    }
}
