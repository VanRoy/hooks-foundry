package com.github.vanroy.hooksfoundry.endpoints.messaging.azure;

import com.azure.core.credential.TokenCredential;
import com.azure.identity.DefaultAzureCredentialBuilder;
import org.jspecify.annotations.Nullable;

/**
 * Microsoft Entra ID credentials of the Azure clients: workload identity (AKS), managed identity
 * (Container Apps, App Service, VMs), environment variables, or the developer's Azure CLI login.
 */
public final class AzureCredentials {

    private AzureCredentials() {
    }

    /**
     * @param clientId client id of a user-assigned managed identity or of the workload identity; when
     *                 absent, the system-assigned identity (or AZURE_CLIENT_ID) is used
     */
    public static TokenCredential create(@Nullable String clientId) {
        DefaultAzureCredentialBuilder builder = new DefaultAzureCredentialBuilder();
        if (clientId != null && !clientId.isBlank()) {
            builder.managedIdentityClientId(clientId).workloadIdentityClientId(clientId);
        }
        return builder.build();
    }
}
