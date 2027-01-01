// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
param name string
param location string
param apiImage string
param scriptImage string
param registryName string
param entraTenantId string
param entraClientId string
param analysisServicesClientId string
param resultLock string
param dataSources array
param dataSourceSecrets array
param containerSubnetId string
param functionSubnetId string
param daxSubnetId string
param storageName string
param insightsName string
param withServer bool
param logsId string
param endpointSubnetId string
param dnsZoneIds object
param databaseServer string
param databaseName string

var databaseUrl = 'jdbc:sqlserver://${databaseServer}:1433;databaseName=${databaseName};encrypt=true;authentication=ActiveDirectoryManagedIdentity'

var roles = {
  blobOwner: 'b7e6dc6d-f1e8-4753-8033-0f276bb0955b'
  blobContributor: 'ba92f5b4-2d11-453d-a403-e96b0029c9fe'
  blobReader: '2a2b9908-6ea1-4ae2-8e65-a410df84e7d1'
  queueContributor: '974c5e8b-45b9-4653-ba55-5f855dd0fb88'
  queueSender: 'c6a89b2d-59bc-44d0-9896-0f6e12d7b80a'
  registryPull: '7f951dda-4ed3-4680-a7ca-43fe172d538d'
  sessionExecutor: '0fb8eba5-a2bb-4abe-b1c1-49dfad359bb0'
}

resource storage 'Microsoft.Storage/storageAccounts@2024-01-01' existing = { name: storageName }
resource registry 'Microsoft.ContainerRegistry/registries@2023-07-01' existing = { name: registryName }
resource insights 'Microsoft.Insights/components@2020-02-02' existing = { name: insightsName }

// Each part has its own identity, with only the access it needs. "scripts" only pulls the script image. "schema" changes the tables of the
// database, and only the job below uses it. "sources" reads data sources for the functions, so that queries cannot use the access the
// functions themselves have.
var identityNames = ['api', 'functions', 'dax', 'scripts', 'sources', 'schema']
var apiIndex = 0
var functionsIndex = 1
var daxIndex = 2
var scriptsIndex = 3
var sourcesIndex = 4
var schemaIndex = 5

resource identities 'Microsoft.ManagedIdentity/userAssignedIdentities@2023-01-31' = [for item in identityNames: {
  name: '${name}-${item}'
  location: location
}]

// The server can read results, but not change them. Only the functions can lock and delete them, which needs the owner role.
var containerGrants = [
  { identity: apiIndex, container: 'results', role: roles.blobReader }
  { identity: apiIndex, container: 'templates', role: roles.blobContributor }
  { identity: functionsIndex, container: 'results', role: roles.blobOwner }
  { identity: functionsIndex, container: 'templates', role: roles.blobReader }
  { identity: daxIndex, container: 'results', role: roles.blobContributor }
]

// Whoever reads a queue also puts messages that fail too often in its poison queue.
var queueGrants = [
  { identity: apiIndex, queue: 'run-requests', role: roles.queueSender }
  { identity: apiIndex, queue: 'run-cancellations', role: roles.queueSender }
  { identity: functionsIndex, queue: 'run-requests', role: roles.queueContributor }
  { identity: functionsIndex, queue: 'run-requests-poison', role: roles.queueContributor }
  { identity: functionsIndex, queue: 'run-cancellations', role: roles.queueContributor }
  { identity: functionsIndex, queue: 'run-cancellations-poison', role: roles.queueContributor }
  { identity: functionsIndex, queue: 'dax-requests', role: roles.queueSender }
  { identity: functionsIndex, queue: 'dax-requests-poison', role: roles.queueContributor }
  { identity: functionsIndex, queue: 'dax-replies', role: roles.queueContributor }
  { identity: functionsIndex, queue: 'dax-replies-poison', role: roles.queueContributor }
  { identity: daxIndex, queue: 'dax-requests', role: roles.queueContributor }
  { identity: daxIndex, queue: 'dax-requests-poison', role: roles.queueContributor }
  { identity: daxIndex, queue: 'dax-replies', role: roles.queueSender }
]

resource grantedContainers 'Microsoft.Storage/storageAccounts/blobServices/containers@2024-01-01' existing = [for grant in containerGrants: {
  name: '${storageName}/default/${grant.container}'
}]

resource containerAccess 'Microsoft.Authorization/roleAssignments@2022-04-01' = [for (grant, i) in containerGrants: {
  name: guid(storage.id, grant.container, name, identityNames[grant.identity], grant.role)
  scope: grantedContainers[i]
  properties: {
    principalId: identities[grant.identity].properties.principalId
    principalType: 'ServicePrincipal'
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', grant.role)
  }
}]

resource grantedQueues 'Microsoft.Storage/storageAccounts/queueServices/queues@2024-01-01' existing = [for grant in queueGrants: {
  name: '${storageName}/default/${grant.queue}'
}]

resource queueAccess 'Microsoft.Authorization/roleAssignments@2022-04-01' = [for (grant, i) in queueGrants: {
  name: guid(storage.id, grant.queue, name, identityNames[grant.identity], grant.role)
  scope: grantedQueues[i]
  properties: {
    principalId: identities[grant.identity].properties.principalId
    principalType: 'ServicePrincipal'
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', grant.role)
  }
}]

resource pullAccess 'Microsoft.Authorization/roleAssignments@2022-04-01' = [for index in [apiIndex, scriptsIndex, schemaIndex]: {
  name: guid(registry.id, name, identityNames[index])
  scope: registry
  properties: {
    principalId: identities[index].properties.principalId
    principalType: 'ServicePrincipal'
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', roles.registryPull)
  }
}]

resource containers 'Microsoft.App/managedEnvironments@2025-01-01' = {
  name: '${name}-containers'
  location: location
  properties: {
    vnetConfiguration: { infrastructureSubnetId: containerSubnetId, internal: true }
    workloadProfiles: [{ name: 'Consumption', workloadProfileType: 'Consumption' }]
    appLogsConfiguration: { destination: 'azure-monitor' }
  }
}

resource containerLogs 'Microsoft.Insights/diagnosticSettings@2021-05-01-preview' = {
  name: 'logs'
  scope: containers
  properties: {
    workspaceId: logsId
    logs: [{ category: 'ContainerAppConsoleLogs', enabled: true }, { category: 'ContainerAppSystemLogs', enabled: true }]
  }
}

// Brings the tables of the database up to date. infra/deploy.sh runs it with the new image before it replaces the server.
resource schema 'Microsoft.App/jobs@2025-01-01' = {
  name: '${name}-schema'
  location: location
  identity: { type: 'UserAssigned', userAssignedIdentities: { '${identities[schemaIndex].id}': {} } }
  properties: {
    environmentId: containers.id
    workloadProfileName: 'Consumption'
    configuration: {
      triggerType: 'Manual'
      replicaTimeout: 1800
      replicaRetryLimit: 0
      manualTriggerConfig: { parallelism: 1, replicaCompletionCount: 1 }
      registries: [{ server: registry.properties.loginServer, identity: identities[schemaIndex].id }]
    }
    template: {
      containers: [
        {
          name: 'schema'
          image: apiImage
          args: ['schema']
          resources: { cpu: json('0.5'), memory: '1Gi' }
          env: [{ name: 'APP_DB_URL', value: '${databaseUrl};msiClientId=${identities[schemaIndex].properties.clientId}' }]
        }
      ]
    }
  }
  dependsOn: [pullAccess]
}

resource api 'Microsoft.App/containerApps@2025-01-01' = if (withServer) {
  name: '${name}-api'
  location: location
  identity: { type: 'UserAssigned', userAssignedIdentities: { '${identities[apiIndex].id}': {} } }
  properties: {
    environmentId: containers.id
    workloadProfileName: 'Consumption'
    configuration: {
      ingress: { external: true, targetPort: 8080, allowInsecure: false }
      registries: [{ server: registry.properties.loginServer, identity: identities[apiIndex].id }]
    }
    template: {
      containers: [
        {
          name: 'api'
          image: apiImage
          // Goes with the limits for results in application.yml and the share of memory for Java in the Dockerfile.
          resources: { cpu: json('2.0'), memory: '4Gi' }
          env: [
            { name: 'APP_DB_URL', value: '${databaseUrl};msiClientId=${identities[apiIndex].properties.clientId}' }
            // Only the job above may change tables. This checks that it has.
            { name: 'MIGRATE_DATABASE', value: 'false' }
            { name: 'APPLICATIONINSIGHTS_CONNECTION_STRING', value: insights.properties.ConnectionString }
            { name: 'JAVA_TOOL_OPTIONS', value: '-javaagent:/app/applicationinsights-agent.jar' }
            // Whoever changed a version of a tool cannot put it in production themselves.
            { name: 'RELEASE_SECOND_PERSON', value: 'true' }
            { name: 'AZURE_CLIENT_ID', value: identities[apiIndex].properties.clientId }
            { name: 'ENTRA_TENANT_ID', value: entraTenantId }
            { name: 'ENTRA_CLIENT_ID', value: entraClientId }
            { name: 'STORAGE_BLOB_ENDPOINT', value: storage.properties.primaryEndpoints.blob }
            { name: 'STORAGE_QUEUE_ENDPOINT', value: storage.properties.primaryEndpoints.queue }
          ]
          probes: [
            { type: 'Startup', httpGet: { path: '/actuator/health', port: 8080 }, periodSeconds: 5, failureThreshold: 30 }
            { type: 'Liveness', httpGet: { path: '/actuator/health/liveness', port: 8080 }, periodSeconds: 15 }
            { type: 'Readiness', httpGet: { path: '/actuator/health/readiness', port: 8080 }, periodSeconds: 10 }
          ]
        }
      ]
      scale: { minReplicas: 1, maxReplicas: 4 }
    }
  }
  dependsOn: [pullAccess, containerAccess, queueAccess]
}

// Runs Groovy: one isolated container per script, without network access.
resource scripts 'Microsoft.App/sessionPools@2025-07-01' = {
  name: '${name}-scripts'
  location: location
  identity: { type: 'UserAssigned', userAssignedIdentities: { '${identities[scriptsIndex].id}': {} } }
  properties: {
    environmentId: containers.id
    poolManagementType: 'Dynamic'
    containerType: 'CustomContainer'
    scaleConfiguration: { maxConcurrentSessions: 20, readySessionInstances: 1 }
    dynamicPoolConfiguration: { lifecycleConfiguration: { lifecycleType: 'Timed', cooldownPeriodInSeconds: 300 } }
    customContainerTemplate: {
      registryCredentials: { server: registry.properties.loginServer, identity: identities[scriptsIndex].id }
      containers: [{ name: 'script-runner', image: scriptImage, resources: { cpu: json('1.0'), memory: '2Gi' } }]
      ingress: { targetPort: 8080 }
    }
    // "None" means code in a session cannot obtain the identity.
    managedIdentitySettings: [{ identity: identities[scriptsIndex].id, lifecycle: 'None' }]
    sessionNetworkConfiguration: { status: 'EgressDisabled' }
  }
  dependsOn: [pullAccess]
}

resource scriptAccess 'Microsoft.Authorization/roleAssignments@2022-04-01' = {
  name: guid(scripts.id, name, 'execute')
  scope: scripts
  properties: {
    principalId: identities[functionsIndex].properties.principalId
    principalType: 'ServicePrincipal'
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', roles.sessionExecutor)
  }
}

module functions 'function-app.bicep' = {
  name: 'functions'
  params: {
    name: '${name}-functions'
    location: location
    runtime: { name: 'java', version: '25' }
    part: 'fun'
    identityId: identities[functionsIndex].id
    clientId: identities[functionsIndex].properties.clientId
    principalId: identities[functionsIndex].properties.principalId
    endpointSubnetId: endpointSubnetId
    dnsZoneIds: dnsZoneIds
    logsId: logsId
    secrets: dataSourceSecrets
    subnetId: functionSubnetId
    storageName: storageName
    insightsName: insightsName
    otherIdentityIds: [identities[sourcesIndex].id]
    settings: [
      { name: 'APP_DB_URL', value: '${databaseUrl};msiClientId=${identities[functionsIndex].properties.clientId}' }
      { name: 'SCRIPT_RUNNER_URL', value: scripts.properties.poolManagementEndpoint }
      { name: 'SCRIPT_RUNNER_SESSIONS', value: 'true' }
      { name: 'DATA_SOURCES', value: string(dataSources) }
      { name: 'DATA_SOURCES_SCHEDULE', value: '0 */5 * * * *' }
      { name: 'RESULT_LOCK', value: resultLock }
      { name: 'SOURCE_CLIENT_ID', value: identities[sourcesIndex].properties.clientId }
    ]
  }
  dependsOn: [containerAccess, queueAccess]
}

module dax 'function-app.bicep' = {
  name: 'dax'
  params: {
    name: '${name}-dax'
    location: location
    runtime: { name: 'dotnet-isolated', version: '10.0' }
    part: 'dax'
    identityId: identities[daxIndex].id
    clientId: identities[daxIndex].properties.clientId
    principalId: identities[daxIndex].properties.principalId
    endpointSubnetId: endpointSubnetId
    dnsZoneIds: dnsZoneIds
    logsId: logsId
    secrets: [{ setting: 'AAS_CERTIFICATE', vaultSecret: 'analysis-services' }]
    subnetId: daxSubnetId
    storageName: storageName
    insightsName: insightsName
    settings: [
      { name: 'AAS_TENANT_ID', value: entraTenantId }
      { name: 'AAS_CLIENT_ID', value: analysisServicesClientId }
    ]
  }
  dependsOn: [containerAccess, queueAccess]
}

output applicationHost string = withServer ? api!.properties.configuration.ingress.fqdn : ''
output apiName string = api.name
output schemaJobName string = schema.name
output functionsApp string = functions.outputs.appName
output functionsVault string = functions.outputs.vaultName
output daxApp string = dax.outputs.appName
output daxVault string = dax.outputs.vaultName
