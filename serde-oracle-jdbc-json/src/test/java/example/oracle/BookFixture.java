package example.oracle;

import io.micronaut.context.annotation.Requires;
import io.micronaut.core.type.Argument;
import io.micronaut.serde.Decoder;
import io.micronaut.serde.Encoder;
import io.micronaut.serde.Serde;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;

import java.io.IOException;

final class BookFixture {
    private BookFixture() {
    }

    // tag::model[]
    @Serdeable
    record Book(String title, Edition edition) {
    }

    @Serdeable
    record Edition(int number) {
    }
    // end::model[]

    @Singleton
    @Requires(property = "spec.edition-serde", value = "true")
    static class EditionSerde implements Serde<Edition> {
        @Override
        public void serialize(Encoder encoder, EncoderContext context, Argument<? extends Edition> type, Edition edition) throws IOException {
            encoder.encodeString("edition-" + edition.number());
        }

        @Override
        public Edition deserialize(Decoder decoder, DecoderContext context, Argument<? super Edition> type) throws IOException {
            String encoded = decoder.decodeString();
            return new Edition(Integer.parseInt(encoded.substring("edition-".length())));
        }
    }
}
