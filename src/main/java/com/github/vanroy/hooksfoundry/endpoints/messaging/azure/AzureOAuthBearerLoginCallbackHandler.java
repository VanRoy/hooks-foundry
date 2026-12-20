package com.github.vanroy.hooksfoundry.endpoints.messaging.azure;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import org.apache.kafka.common.security.auth.AuthenticateCallbackHandler;
import org.apache.kafka.common.security.oauthbearer.OAuthBearerLoginModule;
import org.apache.kafka.common.security.oauthbearer.OAuthBearerToken;
import org.apache.kafka.common.security.oauthbearer.OAuthBearerTokenCallback;
import org.jspecify.annotations.Nullable;

import javax.security.auth.callback.Callback;
import javax.security.auth.callback.UnsupportedCallbackException;
import javax.security.auth.login.AppConfigurationEntry;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Authenticates Kafka clients to Azure Event Hubs with Microsoft Entra ID tokens (managed identity,
 * workload identity, ...), the passwordless alternative to the namespace connection string:
 * <pre>
 * security.protocol: SASL_SSL
 * sasl.mechanism: OAUTHBEARER
 * sasl.jaas.config: org.apache.kafka.common.security.oauthbearer.OAuthBearerLoginModule required;
 * sasl.login.callback.handler.class: com.github.vanroy.hooksfoundry.endpoints.messaging.azure.AzureOAuthBearerLoginCallbackHandler
 * </pre>
 * The token is requested for the namespace of the first bootstrap server. A user-assigned identity is
 * chosen with the {@value #CLIENT_ID_OPTION} option of the JAAS configuration.
 */
public class AzureOAuthBearerLoginCallbackHandler implements AuthenticateCallbackHandler {

    static final String CLIENT_ID_OPTION = "managedIdentityClientId";

    private @Nullable TokenCredential credential;
    private @Nullable TokenRequestContext request;

    @Override
    public void configure(Map<String, ?> configs, String saslMechanism, List<AppConfigurationEntry> jaasConfigEntries) {
        if (!OAuthBearerLoginModule.OAUTHBEARER_MECHANISM.equals(saslMechanism)) {
            throw new IllegalArgumentException("Unexpected SASL mechanism " + saslMechanism + ", OAUTHBEARER expected");
        }
        String clientId = null;
        for (AppConfigurationEntry entry : jaasConfigEntries) {
            Object value = entry.getOptions().get(CLIENT_ID_OPTION);
            if (value != null) {
                clientId = value.toString();
            }
        }
        this.credential = credential(clientId);
        this.request = new TokenRequestContext().addScopes(scope(configs.get("bootstrap.servers")));
    }

    /** {@code https://<namespace>.servicebus.windows.net/.default}, from {@code <namespace>.servicebus.windows.net:9093}. */
    static String scope(@Nullable Object bootstrapServers) {
        if (bootstrapServers == null) {
            throw new IllegalArgumentException("bootstrap.servers is required to derive the Event Hubs namespace");
        }
        String servers = bootstrapServers instanceof List<?> list && !list.isEmpty()
                ? String.valueOf(list.getFirst()) : String.valueOf(bootstrapServers);
        String first = servers.split(",")[0].trim();
        String host = URI.create("kafka://" + first).getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Cannot derive the Event Hubs namespace from bootstrap.servers=" + servers);
        }
        return "https://" + host + "/.default";
    }

    /** Overridable by tests. */
    protected TokenCredential credential(@Nullable String clientId) {
        return AzureCredentials.create(clientId);
    }

    @Override
    public void handle(Callback[] callbacks) throws UnsupportedCallbackException {
        for (Callback callback : callbacks) {
            if (!(callback instanceof OAuthBearerTokenCallback tokenCallback)) {
                throw new UnsupportedCallbackException(callback);
            }
            if (credential == null || request == null) {
                throw new IllegalStateException("Callback handler not configured");
            }
            AccessToken token = credential.getTokenSync(request);
            tokenCallback.token(new Token(token, Set.copyOf(request.getScopes())));
        }
    }

    @Override
    public void close() {
        // Nothing held
    }

    private record Token(AccessToken token, Set<String> scope) implements OAuthBearerToken {

        @Override
        public String value() {
            return token.getToken();
        }

        @Override
        public long lifetimeMs() {
            return token.getExpiresAt().toInstant().toEpochMilli();
        }

        @Override
        public String principalName() {
            // Not checked by Event Hubs, which reads the identity from the token itself
            return "hooks-foundry";
        }

        @Override
        public @Nullable Long startTimeMs() {
            return null;
        }
    }
}
