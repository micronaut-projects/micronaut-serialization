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
package io.micronaut.serde.jackson;

import io.micronaut.core.annotation.Internal;
import io.micronaut.serde.KeyDescriptor;
import io.micronaut.serde.KeysProvider;
import tools.jackson.core.SerializableString;
import tools.jackson.core.io.SerializedString;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.sym.PropertyNameMatcher;
import tools.jackson.core.util.Named;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Contributes Jackson Core key data to {@link io.micronaut.serde.Keys}.
 *
 * @author Denis Stepanov
 * @since 3.1
 */
@Internal
public final class JacksonKeysProvider implements KeysProvider {

    static final int PROPERTY_NAME_MATCHER_INDEX = 0;
    static final int SERIALIZABLE_KEYS_INDEX = 1;
    static final int ENCODED_UTF8_KEYS_INDEX = 2;
    static final int RAW_KEY_MATCHER_INDEX = 3;

    private static final JsonFactory JSON_FACTORY = new JsonFactory();

    @Override
    public Class<?> keysType() {
        return JacksonKeysProvider.class;
    }

    @Override
    public Object[] create(List<String> keys) {
        return create(keys, false);
    }

    @Override
    public Object[] create(List<String> keys, boolean caseInsensitive) {
        List<Named> names = new ArrayList<>(keys.size());
        SerializableString[] serializableKeys = new SerializableString[keys.size()];
        byte[][] encodedUtf8Keys = new byte[keys.size()][];
        int index = 0;
        for (String key : keys) {
            names.add(Named.fromString(key));
            serializableKeys[index] = new SerializedString(key);
            encodedUtf8Keys[index] = Utf8JsonByteEncoder.encodeKeyWithCommaAndColon(key);
            index++;
        }
        return create(names, serializableKeys, encodedUtf8Keys, Utf8JsonKeyMatcher.create(keys, caseInsensitive), caseInsensitive);
    }

    @Override
    public Object[] createWithMetadata(List<KeyDescriptor> keys, boolean caseInsensitive) {
        List<Named> names = new ArrayList<>(keys.size());
        List<String> keyNames = new ArrayList<>(keys.size());
        SerializableString[] serializableKeys = new SerializableString[keys.size()];
        byte[][] encodedUtf8Keys = new byte[keys.size()][];
        int index = 0;
        for (KeyDescriptor key : keys) {
            String name = key.name();
            names.add(Named.fromString(name));
            keyNames.add(name);
            serializableKeys[index] = new SerializedString(name);
            encodedUtf8Keys[index] = Utf8JsonByteEncoder.encodeKeyWithCommaAndColon(name);
            index++;
        }
        return create(names, serializableKeys, encodedUtf8Keys, Utf8JsonKeyMatcher.create(keyNames, caseInsensitive), caseInsensitive);
    }

    private Object[] create(List<Named> names,
                            SerializableString[] serializableKeys,
                            byte[][] encodedUtf8Keys,
                            Utf8JsonKeyMatcher rawKeyMatcher,
                            boolean caseInsensitive) {
        PropertyNameMatcher propertyNameMatcher = caseInsensitive
            ? JSON_FACTORY.constructCINameMatcher(names, false, Locale.ROOT)
            : JSON_FACTORY.constructNameMatcher(names, false);
        Object[] jacksonKeys = new Object[RAW_KEY_MATCHER_INDEX + 1];
        jacksonKeys[PROPERTY_NAME_MATCHER_INDEX] = propertyNameMatcher;
        jacksonKeys[SERIALIZABLE_KEYS_INDEX] = serializableKeys;
        jacksonKeys[ENCODED_UTF8_KEYS_INDEX] = encodedUtf8Keys;
        jacksonKeys[RAW_KEY_MATCHER_INDEX] = rawKeyMatcher;
        return jacksonKeys;
    }
}
