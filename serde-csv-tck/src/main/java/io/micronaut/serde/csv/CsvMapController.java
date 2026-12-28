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
package io.micronaut.serde.csv;

import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import io.micronaut.serde.csv.annotation.CsvFormat;
import java.util.List;
import java.util.Map;

/**
 * Test fixture: a controller that declares the CSV columns of maps on the type argument.
 */
@Controller("/csv-maps")
public class CsvMapController {

    /**
     * @param rows The rows
     * @return The rows
     */
    @Post(uri = "/echo", consumes = MediaType.TEXT_CSV, produces = MediaType.TEXT_CSV)
    public List<@CsvFormat(columns = {"id", "name"}) Map<String, String>> echo(
        @Body List<@CsvFormat(columns = {"id", "name"}) Map<String, String>> rows) {
        return rows;
    }

    /**
     * @param shapes The shapes
     * @return The shapes
     */
    @Post(uri = "/shapes", consumes = MediaType.TEXT_CSV, produces = MediaType.TEXT_CSV)
    public List<CsvShape> shapes(@Body List<CsvShape> shapes) {
        return shapes;
    }
}
