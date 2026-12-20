// Hooks Foundry on Azure Container Apps: a Service Bus queue in, signed webhooks out.
// Passwordless: one user-assigned identity for Service Bus (app and KEDA scaler) and PostgreSQL.
// See README.md for the steps that follow the deployment (database role, rules upload).

@description('Location of the resources.')
param location string = resourceGroup().location

@description('Prefix of the resource names (lowercase letters and digits).')
@maxLength(12)
param prefix string = 'hooksfoundry'

@description('Hooks Foundry image.')
param image string = 'ghcr.io/vanroy/hooks-foundry:latest'

@description('Object id of the Entra ID user or group administering PostgreSQL (e.g. az ad signed-in-user show --query id).')
param postgresAdminObjectId string

@description('Name of that administrator (user principal name or group name).')
param postgresAdminName string

@description('Type of that administrator.')
@allowed(['User', 'Group', 'ServicePrincipal'])
param postgresAdminType string = 'User'

var suffix = uniqueString(resourceGroup().id)
var queueName = 'hooks-foundry-orders'

// ---------- identity ----------

resource identity 'Microsoft.ManagedIdentity/userAssignedIdentities@2023-01-31' = {
  name: '${prefix}-identity'
  location: location
}

// ---------- Service Bus ----------

resource serviceBus 'Microsoft.ServiceBus/namespaces@2024-01-01' = {
  name: '${prefix}-bus-${suffix}'
  location: location
  // Standard: topic subscriptions can forward to the queue (retries are kept in PostgreSQL)
  sku: { name: 'Standard', tier: 'Standard' }
  properties: {
    disableLocalAuth: true
  }
}

resource queue 'Microsoft.ServiceBus/namespaces/queues@2024-01-01' = {
  parent: serviceBus
  name: queueName
  properties: {
    lockDuration: 'PT1M'
    maxDeliveryCount: 10
    defaultMessageTimeToLive: 'P4D'
    deadLetteringOnMessageExpiration: true
    requiresSession: false
  }
}

// Data Owner rather than Receiver: the KEDA scaler reads the queue length, and Hooks Foundry checks the
// queue settings at startup, both needing Manage rights. Scoped to the queue.
var serviceBusDataOwner = '090c5cfd-751d-490a-894a-3ce6f1109419'

resource queueAccess 'Microsoft.Authorization/roleAssignments@2022-04-01' = {
  scope: queue
  name: guid(queue.id, identity.id, serviceBusDataOwner)
  properties: {
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', serviceBusDataOwner)
    principalId: identity.properties.principalId
    principalType: 'ServicePrincipal'
  }
}

// ---------- PostgreSQL (Entra ID authentication only) ----------

resource postgres 'Microsoft.DBforPostgreSQL/flexibleServers@2024-08-01' = {
  name: '${prefix}-db-${suffix}'
  location: location
  sku: { name: 'Standard_B1ms', tier: 'Burstable' }
  properties: {
    version: '16'
    storage: { storageSizeGB: 32 }
    authConfig: {
      activeDirectoryAuth: 'Enabled'
      passwordAuth: 'Disabled'
      tenantId: subscription().tenantId
    }
  }
}

resource postgresAdmin 'Microsoft.DBforPostgreSQL/flexibleServers/administrators@2024-08-01' = {
  parent: postgres
  name: postgresAdminObjectId
  properties: {
    principalName: postgresAdminName
    principalType: postgresAdminType
    tenantId: subscription().tenantId
  }
}

resource database 'Microsoft.DBforPostgreSQL/flexibleServers/databases@2024-08-01' = {
  parent: postgres
  name: 'hooks'
}

// Reachable from Azure services only. In production, prefer VNet integration and private access.
resource postgresFirewall 'Microsoft.DBforPostgreSQL/flexibleServers/firewallRules@2024-08-01' = {
  parent: postgres
  name: 'AllowAzureServices'
  properties: {
    startIpAddress: '0.0.0.0'
    endIpAddress: '0.0.0.0'
  }
}

// ---------- rules: Azure Files share ----------

resource storage 'Microsoft.Storage/storageAccounts@2023-05-01' = {
  name: take('${prefix}${suffix}', 24)
  location: location
  kind: 'StorageV2'
  sku: { name: 'Standard_LRS' }
  properties: {
    minimumTlsVersion: 'TLS1_2'
    allowBlobPublicAccess: false
  }
}

resource fileService 'Microsoft.Storage/storageAccounts/fileServices@2023-05-01' = {
  parent: storage
  name: 'default'
}

resource rulesShare 'Microsoft.Storage/storageAccounts/fileServices/shares@2023-05-01' = {
  parent: fileService
  name: 'rules'
  properties: { shareQuota: 1 }
}

// ---------- Container Apps ----------

resource logs 'Microsoft.OperationalInsights/workspaces@2023-09-01' = {
  name: '${prefix}-logs'
  location: location
  properties: {
    sku: { name: 'PerGB2018' }
    retentionInDays: 30
  }
}

resource environment 'Microsoft.App/managedEnvironments@2025-01-01' = {
  name: '${prefix}-env'
  location: location
  properties: {
    appLogsConfiguration: {
      destination: 'log-analytics'
      logAnalyticsConfiguration: {
        customerId: logs.properties.customerId
        sharedKey: logs.listKeys().primarySharedKey
      }
    }
  }
}

// Azure Files mounts authenticate with the account key
resource rulesStorage 'Microsoft.App/managedEnvironments/storages@2025-01-01' = {
  parent: environment
  name: 'rules'
  properties: {
    azureFile: {
      accountName: storage.name
      accountKey: storage.listKeys().keys[0].value
      shareName: rulesShare.name
      accessMode: 'ReadOnly'
    }
  }
}

// Hooks Foundry settings, as Spring's JSON configuration: no Kafka, one Service Bus connector
var settings = {
  'hooks-foundry': {
    connectors: {
      // Replaces the packaged Kafka connector
      kafka: ''
      'service-bus': [
        {
          name: 'orders-bus'
          namespace: '${serviceBus.name}.servicebus.windows.net'
          queue: queueName
          format: 'eventgrid'
        }
      ]
    }
  }
}

resource app 'Microsoft.App/containerApps@2025-01-01' = {
  name: '${prefix}-app'
  location: location
  identity: {
    type: 'UserAssigned'
    userAssignedIdentities: { '${identity.id}': {} }
  }
  dependsOn: [queueAccess, postgresAdmin, database, postgresFirewall]
  properties: {
    environmentId: environment.id
    configuration: {
      // No authentication on the REST API and admin console: reachable from the environment only
      ingress: {
        external: false
        targetPort: 8080
      }
    }
    template: {
      containers: [
        {
          name: 'hooks-foundry'
          image: image
          resources: { cpu: json('0.5'), memory: '1Gi' }
          env: [
            { name: 'AZURE_CLIENT_ID', value: identity.properties.clientId }
            {
              name: 'SPRING_DATASOURCE_URL'
              value: 'jdbc:postgresql://${postgres.properties.fullyQualifiedDomainName}:5432/hooks?sslmode=require&authenticationPluginClassName=com.azure.identity.extensions.jdbc.postgresql.AzurePostgresqlAuthenticationPlugin'
            }
            // The database role of the identity, created after the deployment (README.md)
            { name: 'SPRING_DATASOURCE_USERNAME', value: identity.name }
            { name: 'SPRING_APPLICATION_JSON', value: string(settings) }
          ]
          volumeMounts: [
            { volumeName: 'rules', mountPath: '/etc/hooks-foundry/rules' }
          ]
          probes: [
            {
              type: 'Liveness'
              httpGet: { path: '/actuator/health/liveness', port: 8080 }
              initialDelaySeconds: 10
            }
            {
              type: 'Readiness'
              httpGet: { path: '/actuator/health/readiness', port: 8080 }
              initialDelaySeconds: 5
            }
          ]
        }
      ]
      volumes: [
        { name: 'rules', storageType: 'AzureFile', storageName: rulesStorage.name }
      ]
      scale: {
        // At least one replica: retries are messages scheduled on the queue, consumed by a running replica
        minReplicas: 1
        maxReplicas: 5
        rules: [
          {
            name: 'queue-length'
            custom: {
              type: 'azure-servicebus'
              identity: identity.id
              metadata: {
                namespace: serviceBus.name
                queueName: queueName
                messageCount: '100'
              }
            }
          }
        ]
      }
    }
  }
}

output serviceBusNamespace string = '${serviceBus.name}.servicebus.windows.net'
output queueName string = queueName
output postgresHost string = postgres.properties.fullyQualifiedDomainName
output identityName string = identity.name
output storageAccount string = storage.name
output appFqdn string = app.properties.configuration.ingress.fqdn
