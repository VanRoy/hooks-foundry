# Hooks Foundry on Azure Container Apps

`main.bicep` deploys:

- a user-assigned **managed identity**, used for everything (no secret in the app);
- a **Service Bus** namespace (Standard, local auth disabled) and the `hooks-foundry-orders` queue;
- a **PostgreSQL** flexible server, with Microsoft Entra ID authentication only;
- an **Azure Files** share holding the rule files, mounted read-only at `/etc/hooks-foundry/rules`;
- a **Container Apps** environment and app, internal ingress only (the REST API and console have no authentication), scaled by KEDA on the queue length.

## Deploy

```shell
az group create --name hooks-foundry --location westeurope
az deployment group create --resource-group hooks-foundry --template-file main.bicep \
  --parameters postgresAdminObjectId=$(az ad signed-in-user show --query id -o tsv) \
               postgresAdminName=$(az ad signed-in-user show --query userPrincipalName -o tsv)
```

The app starts failing until the two steps below are done: its database role doesn't exist yet, and it has no rules.

## Create the database role of the identity

As the Entra ID administrator, in the `postgres` database:

```shell
export PGPASSWORD=$(az account get-access-token --resource-type oss-rdbms --query accessToken -o tsv)
psql "host=<postgresHost> dbname=postgres user=<your user principal name> sslmode=require" \
  -c "SELECT * FROM pgaadauth_create_principal('<identityName>', false, false);"
psql "host=<postgresHost> dbname=hooks user=<your user principal name> sslmode=require" \
  -c 'GRANT ALL ON DATABASE hooks TO "<identityName>"; GRANT ALL ON SCHEMA public TO "<identityName>";'
```

`<postgresHost>` and `<identityName>` are outputs of the deployment. Your client IP must be allowed by the server's firewall.

## Upload the rules

```shell
az storage file upload-batch --account-name <storageAccount> --destination rules --source rules --auth-mode login --enable-file-backup-request-intent
az containerapp revision restart --resource-group hooks-foundry --name hooksfoundry-app \
  --revision $(az containerapp show -g hooks-foundry -n hooksfoundry-app --query properties.latestRevisionName -o tsv)
```

Rules are read at startup only: restart the revision after each change.
`rules/orders.yaml` matches the Event Grid events of `order-created.json`.

## Route events to the queue

For example, from an Event Grid custom topic:

```shell
az eventgrid event-subscription create --name hooks-foundry \
  --source-resource-id <topic resource id> \
  --endpoint-type servicebusqueue \
  --endpoint $(az servicebus queue show -g hooks-foundry --namespace-name <namespace name> -n hooks-foundry-orders --query id -o tsv)
```

The connector is configured with `format: eventgrid`. For the CloudEvents schema, use `cloudevents` instead (`SPRING_APPLICATION_JSON` in `main.bicep`).

## Going further

- Put the environment in a VNet, with private endpoints for Service Bus, PostgreSQL and Storage.
- Pin the image to a version tag instead of `latest`.
- See the [Azure integration](https://vanroy.github.io/hooks-foundry/hooks-foundry/azure.html) page of the documentation.
