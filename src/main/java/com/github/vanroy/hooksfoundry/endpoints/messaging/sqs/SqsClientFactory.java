package com.github.vanroy.hooksfoundry.endpoints.messaging.sqs;

import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.ssl.SslBundle;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

import java.net.URI;
import java.time.Duration;

/**
 * Builds the SQS client of a connector. Credentials come from the SDK's default chain
 * (environment, web identity / IRSA, ECS task role, instance profile, ...).
 */
final class SqsClientFactory {

    private SqsClientFactory() {
    }

    static SqsClient create(ConnectorsProperties.Sqs properties, @Nullable SslBundle sslBundle) {
        UrlConnectionHttpClient.Builder http = UrlConnectionHttpClient.builder()
                .connectionTimeout(Duration.ofSeconds(5))
                // Long polling holds the response for up to wait-time
                .socketTimeout(properties.getWaitTime().plusSeconds(10));
        if (sslBundle != null) {
            http.tlsTrustManagersProvider(() -> sslBundle.getManagers().getTrustManagers());
        }
        var builder = SqsClient.builder().httpClient(http.build());
        if (properties.getRegion() != null) {
            builder.region(Region.of(properties.getRegion()));
        }
        if (properties.getEndpoint() != null) {
            builder.endpointOverride(URI.create(properties.getEndpoint()));
        }
        return builder.build();
    }
}
