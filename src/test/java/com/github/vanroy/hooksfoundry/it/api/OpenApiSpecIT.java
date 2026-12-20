package com.github.vanroy.hooksfoundry.it.api;

import com.github.vanroy.hooksfoundry.it.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The OpenAPI description published with the documentation must match the running API.
 * After an API change, regenerate it: {@code UPDATE_OPENAPI=true ./gradlew test --tests OpenApiSpecIT}.
 */
class OpenApiSpecIT extends AbstractIntegrationTest {

    static final Path PUBLISHED = Path.of("docs/modules/ROOT/attachments/openapi.yaml");

    @Test
    void publishedSpecMatchesTheApi() throws IOException {
        byte[] body = restTestClient.get().uri("/v3/api-docs.yaml").exchange()
                .expectStatus().isOk()
                .expectBody().returnResult().getResponseBodyContent();
        String actual = new String(body == null ? new byte[0] : body, StandardCharsets.UTF_8);
        assertThat(actual).contains("/tenants/{tenantId}/subscriptions").doesNotContain("/ui/");

        if (Boolean.parseBoolean(System.getenv("UPDATE_OPENAPI"))) {
            Files.createDirectories(PUBLISHED.getParent());
            Files.writeString(PUBLISHED, actual);
        }
        assertThat(PUBLISHED)
                .withFailMessage("%s is out of date: run UPDATE_OPENAPI=true ./gradlew test --tests OpenApiSpecIT", PUBLISHED)
                .exists()
                .hasContent(actual);
    }
}
