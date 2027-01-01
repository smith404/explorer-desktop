// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
// A Flex Consumption function app that uses a managed identity for everything. Its code and its secrets are in a storage account and a
// vault of its own, so that no other part of the application can read or replace them.
param name string
@description('Short name of this part, for resources whose names must be short.')
@maxLength(3)
param part string
param location string
param runtime object
param identityId string
param clientId string
param principalId string
param subnetId string
param endpointSubnetId string
param dnsZoneIds object
@description('Account with the results and queues that the parts share.')
param storageName string
param insightsName string
param logsId string
param settings array
@description('Settings whose value is in the vault of this app: { setting, vaultSecret }.')
param secrets array = []
param otherIdentityIds array = []

var suffix = uniqueString(resourceGroup().id, name)
var roles = {
  blobOwner: 'b7e6dc6d-f1e8-4753-8033-0f276bb0955b'
  queueContributor: '974c5e8b-45b9-4653-ba55-5f855dd0fb88'
  tableContributor: '0a9a7e1f-b9d0-4cc4-a60d-0319b160aaa3'
  secretsUser: '4633458b-17de-408a-b874-0445c86b69e6'
}

resource shared 'Microsoft.Storage/storageAccounts@2024-01-01' existing = { name: storageName }
resource insights 'Microsoft.Insights/components@2020-02-02' existing = { name: insightsName }

// The code of this app, and what the Functions host itself needs, such as the progress of each run.
resource host 'Microsoft.Storage/storageAccounts@2024-01-01' = {
  name: take('${replace(name, '-', '')}${suffix}', 24)
  location: location
  kind: 'StorageV2'
  sku: { name: 'Standard_ZRS' }
  properties: {
    allowBlobPublicAccess: false
    encryption: {
      keySource: 'Microsoft.Storage'
      requireInfrastructureEncryption: true
      services: { blob: { enabled: true, keyType: 'Account' }, file: { enabled: true, keyType: 'Account' } }
    }
    allowSharedKeyAccess: false
    minimumTlsVersion: 'TLS1_2'
    publicNetworkAccess: 'Disabled'
    supportsHttpsTrafficOnly: true
    networkAcls: { defaultAction: 'Deny', bypass: 'None' }
  }

  resource blobs 'blobServices' = {
    name: 'default'
    properties: { deleteRetentionPolicy: { enabled: true, days: 7 } }
    resource code 'containers' = { name: 'code' }
  }
}

resource vault 'Microsoft.KeyVault/vaults@2024-11-01' = {
  name: take('${split(name, '-')[0]}-${part}-${suffix}', 24)
  location: location
  properties: {
    tenantId: tenant().tenantId
    sku: { family: 'A', name: 'standard' }
    enableRbacAuthorization: true
    enablePurgeProtection: true
    publicNetworkAccess: 'Disabled'
    networkAcls: { defaultAction: 'Deny', bypass: 'None' }
  }
}

resource vaultLogs 'Microsoft.Insights/diagnosticSettings@2021-05-01-preview' = {
  name: 'logs'
  scope: vault
  properties: { workspaceId: logsId, logs: [{ category: 'AuditEvent', enabled: true }] }
}

module endpoints 'private-endpoints.bicep' = {
  name: '${part}-endpoints'
  params: {
    location: location
    subnetId: endpointSubnetId
    dnsZoneIds: dnsZoneIds
    endpoints: [
      { name: '${name}-blob', target: host.id, group: 'blob' }
      { name: '${name}-queue', target: host.id, group: 'queue' }
      { name: '${name}-table', target: host.id, group: 'table' }
      { name: '${name}-vault', target: vault.id, group: 'vault' }
    ]
  }
}

resource hostAccess 'Microsoft.Authorization/roleAssignments@2022-04-01' = [for role in [roles.blobOwner, roles.queueContributor, roles.tableContributor]: {
  name: guid(host.id, principalId, role)
  scope: host
  properties: {
    principalId: principalId
    principalType: 'ServicePrincipal'
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', role)
  }
}]

resource vaultAccess 'Microsoft.Authorization/roleAssignments@2022-04-01' = {
  name: guid(vault.id, principalId, roles.secretsUser)
  scope: vault
  properties: {
    principalId: principalId
    principalType: 'ServicePrincipal'
    roleDefinitionId: subscriptionResourceId('Microsoft.Authorization/roleDefinitions', roles.secretsUser)
  }
}

resource plan 'Microsoft.Web/serverfarms@2024-04-01' = {
  name: '${name}-plan'
  location: location
  kind: 'functionapp'
  sku: { tier: 'FlexConsumption', name: 'FC1' }
  properties: { reserved: true }
}

resource app 'Microsoft.Web/sites@2024-04-01' = {
  name: '${name}-${uniqueString(resourceGroup().id)}'
  location: location
  kind: 'functionapp,linux'
  identity: { type: 'UserAssigned', userAssignedIdentities: toObject(concat([identityId], otherIdentityIds), id => id, id => {}) }
  properties: {
    serverFarmId: plan.id
    httpsOnly: true
    publicNetworkAccess: 'Disabled'
    keyVaultReferenceIdentity: identityId
    virtualNetworkSubnetId: subnetId
    functionAppConfig: {
      deployment: {
        storage: {
          type: 'blobContainer'
          value: '${host.properties.primaryEndpoints.blob}${host::blobs::code.name}'
          authentication: { type: 'UserAssignedIdentity', userAssignedIdentityResourceId: identityId }
        }
      }
      runtime: runtime
      scaleAndConcurrency: { instanceMemoryMB: 4096, maximumInstanceCount: 40 }
    }
    siteConfig: {
      minTlsVersion: '1.2'
      appSettings: concat([
        { name: 'AzureWebJobsStorage__accountName', value: host.name }
        { name: 'AzureWebJobsStorage__credential', value: 'managedidentity' }
        { name: 'AzureWebJobsStorage__clientId', value: clientId }
        { name: 'AppStorage__blobServiceUri', value: shared.properties.primaryEndpoints.blob }
        { name: 'AppStorage__queueServiceUri', value: shared.properties.primaryEndpoints.queue }
        { name: 'AppStorage__credential', value: 'managedidentity' }
        { name: 'AppStorage__clientId', value: clientId }
        { name: 'AZURE_CLIENT_ID', value: clientId }
        { name: 'APPLICATIONINSIGHTS_CONNECTION_STRING', value: insights.properties.ConnectionString }
      ], settings, map(secrets, item => {
        name: item.setting
        value: '@Microsoft.KeyVault(VaultName=${vault.name};SecretName=${item.vaultSecret})'
      }))
    }
  }
  dependsOn: [endpoints, hostAccess, vaultAccess]
}

output appName string = app.name
output vaultName string = vault.name
