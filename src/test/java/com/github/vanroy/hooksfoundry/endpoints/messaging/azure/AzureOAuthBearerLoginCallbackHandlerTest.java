package com.github.vanroy.hooksfoundry.endpoints.messaging.azure;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import org.apache.kafka.common.security.oauthbearer.OAuthBearerLoginModule;
import org.apache.kafka.common.security.oauthbearer.OAuthBearerTokenCallback;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import javax.security.auth.callback.Callback;
import javax.security.auth.login.AppConfigurationEntry;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AzureOAuthBearerLoginCallbackHandlerTest {

    private static final OffsetDateTime EXPIRES_AT = OffsetDateTime.of(2026, 12, 20, 12, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void requestsATokenForTheNamespaceOfTheBootstrapServers() throws Exception {
        List<TokenRequestContext> requests = new ArrayList<>();
        List<@Nullable String> clientIds = new ArrayList<>();
        var handler = new AzureOAuthBearerLoginCallbackHandler() {
            @Override
            protected TokenCredential credential(@Nullable String clientId) {
                clientIds.add(clientId);
                return new TokenCredential() {
                    @Override
                    public Mono<AccessToken> getToken(TokenRequestContext request) {
                        return Mono.fromSupplier(() -> getTokenSync(request));
                    }

                    @Override
                    public AccessToken getTokenSync(TokenRequestContext request) {
                        requests.add(request);
                        return new AccessToken("jwt", EXPIRES_AT);
                    }
                };
            }
        };
        handler.configure(Map.of("bootstrap.servers", List.of("shop.servicebus.windows.net:9093")),
                OAuthBearerLoginModule.OAUTHBEARER_MECHANISM,
                List.of(new AppConfigurationEntry(OAuthBearerLoginModule.class.getName(),
                        AppConfigurationEntry.LoginModuleControlFlag.REQUIRED,
                        Map.of(AzureOAuthBearerLoginCallbackHandler.CLIENT_ID_OPTION, "client-1"))));

        OAuthBearerTokenCallback callback = new OAuthBearerTokenCallback();
        handler.handle(new Callback[]{callback});

        assertThat(clientIds).containsExactly("client-1");
        assertThat(requests).singleElement().satisfies(request ->
                assertThat(request.getScopes()).containsExactly("https://shop.servicebus.windows.net/.default"));
        var token = Objects.requireNonNull(callback.token());
        assertThat(token.value()).isEqualTo("jwt");
        assertThat(token.lifetimeMs()).isEqualTo(EXPIRES_AT.toInstant().toEpochMilli());
    }

    @Test
    void derivesTheScopeFromTheFirstServer() {
        assertThat(AzureOAuthBearerLoginCallbackHandler.scope("a.servicebus.windows.net:9093,b.servicebus.windows.net:9093"))
                .isEqualTo("https://a.servicebus.windows.net/.default");
        assertThatThrownBy(() -> AzureOAuthBearerLoginCallbackHandler.scope(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
