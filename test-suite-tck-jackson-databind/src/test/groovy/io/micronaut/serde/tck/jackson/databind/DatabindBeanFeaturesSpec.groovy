package io.micronaut.serde.tck.jackson.databind

import io.micronaut.serde.jackson.BeanFeaturesSpec

/**
 * How the format features of a property reach what it holds, with Jackson Databind. It differs from Micronaut
 * Serialization in two ways, which the two methods say.
 */
class DatabindBeanFeaturesSpec extends BeanFeaturesSpec {

    @Override
    protected boolean supportsClassLevelJsonFormatPropagation() {
        false
    }

    @Override
    protected boolean appliesFeaturesToHeldBeans() {
        false
    }
}
