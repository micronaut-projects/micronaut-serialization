/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.serde;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.convert.ConversionService;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.config.SerdeConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.config.naming.PropertyNamingStrategy;
import io.micronaut.serde.exceptions.SerdeException;
import io.micronaut.serde.reference.PropertyReference;
import io.micronaut.serde.reference.SerializationReference;
import io.micronaut.serde.util.BuiltInScalarSerializerLookup;
import io.micronaut.serde.util.DocumentContextTracker;
import io.micronaut.serde.util.DocumentSerdes;
import io.micronaut.serde.util.GeneratedSerdeWholeFloatsUtil;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;

/**
 * Encoder context with overridden serialization features.
 *
 * @since 3.0
 */
@Internal
final class FeatureEncoderContext implements Serializer.EncoderContext, DocumentSerdes.Delegating, DocumentContextTracker, BuiltInScalarSerializerLookup {
    private final Serializer.EncoderContext delegate;
    private final Set<SerializationConfiguration.Feature> features;

    FeatureEncoderContext(Serializer.EncoderContext delegate, Set<SerializationConfiguration.Feature> features) {
        this.delegate = delegate;
        this.features = features;
    }

    @Override
    public ConversionService getConversionService() {
        return delegate.getConversionService();
    }

    @Override
    public boolean hasView(Class<?>... views) {
        return delegate.hasView(views);
    }

    @Override
    @Nullable
    public <B, P> SerializationReference<B, P> resolveReference(SerializationReference<B, P> reference) {
        return delegate.resolveReference(reference);
    }

    @Override
    public void close() throws IOException {
        delegate.close();
    }

    @Override
    public Object documentSerdesOwner() {
        return delegate;
    }

    @Override
    public Optional<SerdeConfiguration> getSerdeConfiguration() {
        return delegate.getSerdeConfiguration();
    }

    @Override
    public Optional<SerializationConfiguration> getSerializationConfiguration() {
        return delegate.getSerializationConfiguration();
    }

    @Override
    public Set<SerializationConfiguration.Feature> getFeatures() {
        return features;
    }

    @Override
    public <T, D extends Serializer<? extends T>> D findCustomSerializer(Class<? extends D> serializerClass) throws SerdeException {
        return delegate.findCustomSerializer(serializerClass);
    }

    @Override
    public <T> Serializer<? super T> findSerializer(Argument<? extends T> forType) throws SerdeException {
        return delegate.findSerializer(forType);
    }

    @Override
    public <D extends PropertyNamingStrategy> D findNamingStrategy(Class<? extends D> namingStrategyClass) throws SerdeException {
        return delegate.findNamingStrategy(namingStrategyClass);
    }

    @Override
    public <B, P> void pushManagedRef(PropertyReference<B, P> reference) {
        delegate.pushManagedRef(reference);
    }

    @Override
    public void popManagedRef() {
        delegate.popManagedRef();
    }

    @Override
    public void markDocumentBound() {
        DocumentContextTracker.markDocumentBound(delegate);
    }

    @Override
    public int documentBindings() {
        return DocumentContextTracker.documentBindings(delegate);
    }

    @Override
    public boolean hasBuiltInScalarSerializers(int scalars) {
        // The features do not change which serializer is selected for a type
        return GeneratedSerdeWholeFloatsUtil.hasBuiltInSerializers(delegate, scalars);
    }
}
