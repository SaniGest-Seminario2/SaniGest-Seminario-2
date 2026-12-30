package com.sanigest.gateway.openapi;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** {@code openapi.json} is committed: the frontend generates its types from it without building the backend. */
class OpenApiDocumentTest {

    private static final Path FILE = Path.of("openapi.json");
    private static final String HOW = """
        openapi.json is out of date. Regenerate it, and then the frontend's types:
          mvn test -pl services/gateway-service -Dtest=OpenApiDocumentTest -Dopenapi.write=true
          npm run api:types    (in sanigest-frontend-seminario)
        """;

    @Test
    void theCommittedDocumentIsTheOneOfTheCode() throws IOException {
        String document = new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(OpenApiDocument.build())
            .replace("\r\n", "\n") + "\n";
        if (Boolean.getBoolean("openapi.write")) Files.writeString(FILE, document);
        assertEquals(Files.exists(FILE) ? Files.readString(FILE).replace("\r\n", "\n") : "", document, HOW);
    }
}
