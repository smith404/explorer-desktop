// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
param name string
param location string
param subnetId string
param dnsZoneIds object
param sqlAdminGroupName string
param sqlAdminGroupId string
param logsId string

var suffix = uniqueString(resourceGroup().id, name)
// The poison queues take messages that failed too often.
var queueNames = ['run-requests', 'run-requests-poison', 'run-cancellations', 'run-cancellations-poison', 'dax-requests', 'dax-requests-poison', 'dax-replies', 'dax-replies-poison']
var containerNames = ['results', 'templates']

resource storage 'Microsoft.Storage/storageAccounts@2024-01-01' = {
  name: take('${name}${suffix}', 24)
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
    // Locking a result needs versions.
    properties: { deleteRetentionPolicy: { enabled: true, days: 7 }, isVersioningEnabled: true }
    resource containers 'containers' = [for item in containerNames: {
      name: item
      properties: item == 'results' ? { immutableStorageWithVersioning: { enabled: true } } : {}
    }]
  }

  resource queues 'queueServices' = {
    name: 'default'
    resource list 'queues' = [for item in queueNames: { name: item }]
  }

  // The functions delete results, because each tool says how long it keeps them. This only removes old versions of other files.
  resource expiry 'managementPolicies' = {
    name: 'default'
    properties: {
      policy: {
        rules: [
          {
            name: 'remove-old-versions'
            type: 'Lifecycle'
            definition: {
              filters: { blobTypes: ['blockBlob'] }
              actions: { version: { delete: { daysAfterCreationGreaterThan: 7 } } }
            }
          }
        ]
      }
    }
  }
}

resource sql 'Microsoft.Sql/servers@2023-08-01' = {
  name: '${name}-${suffix}'
  location: location
  properties: {
    minimalTlsVersion: '1.2'
    publicNetworkAccess: 'Disabled'
    administrators: {
      administratorType: 'ActiveDirectory'
      azureADOnlyAuthentication: true
      principalType: 'Group'
      login: sqlAdminGroupName
      sid: sqlAdminGroupId
      tenantId: tenant().tenantId
    }
  }

  resource database 'databases' = {
    name: 'explorer'
    location: location
    sku: { name: 'GP_S_Gen5_2', tier: 'GeneralPurpose' }
    properties: { autoPauseDelay: -1, minCapacity: json('0.5'), zoneRedundant: false }
  }

  resource auditing 'auditingSettings' = {
    name: 'default'
    properties: { state: 'Enabled', isAzureMonitorTargetEnabled: true, retentionDays: 90 }
  }
}

// The audit of a whole server goes through its "master" database.
resource master 'Microsoft.Sql/servers/databases@2023-08-01' existing = { parent: sql, name: 'master' }

resource sqlLogs 'Microsoft.Insights/diagnosticSettings@2021-05-01-preview' = {
  name: 'audit'
  scope: master
  properties: { workspaceId: logsId, logs: [{ category: 'SQLSecurityAuditEvents', enabled: true }] }
  dependsOn: [sql::database]
}

// Who changed or deleted a result.
resource blobLogs 'Microsoft.Insights/diagnosticSettings@2021-05-01-preview' = {
  name: 'changes'
  scope: storage::blobs
  properties: { workspaceId: logsId, logs: [{ category: 'StorageWrite', enabled: true }, { category: 'StorageDelete', enabled: true }] }
}

module endpoints 'private-endpoints.bicep' = {
  name: 'data-endpoints'
  params: {
    location: location
    subnetId: subnetId
    dnsZoneIds: dnsZoneIds
    endpoints: [
      { name: '${name}-blob', target: storage.id, group: 'blob' }
      { name: '${name}-queue', target: storage.id, group: 'queue' }
      { name: '${name}-sql', target: sql.id, group: 'sqlServer' }
    ]
  }
}

output storageName string = storage.name
output databaseServer string = sql.properties.fullyQualifiedDomainName
output databaseName string = sql::database.name
