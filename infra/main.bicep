// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
// Explorer Desktop in one resource group. Data services have no public access; see docs/DEPLOY.md for the one exception.
targetScope = 'resourceGroup'

@description('Short name used in every resource name.')
@minLength(3)
@maxLength(11)
param name string
param location string = resourceGroup().location
@description('Images, such as myregistry.azurecr.io/api:1.0.')
param apiImage string
param scriptImage string
@description('Existing registry that holds the images.')
param registryName string
param entraTenantId string = tenant().tenantId
@description('App registration that users sign in to.')
param entraClientId string
@description('Entra group that administers the application database.')
param sqlAdminGroupName string
param sqlAdminGroupId string
@description('Service principal that can read the Analysis Services models.')
param analysisServicesClientId string
@description('How results are protected when their tool wants that nobody can change them. Locked: nobody can undo it, and the storage account cannot be deleted before the last one ends, so use it for production. Unlocked: someone with enough rights can undo it, so use it for trying out.')
@allowed(['Locked', 'Unlocked'])
param resultLock string
@description('What tools can read. Each has name, environments, type, description, server, database, and for a password also username and secret. See docs/DEPLOY.md.')
param dataSources array
@description('Passwords for data sources that cannot use a managed identity: { setting: "SRC_SALES", vaultSecret: "sales-reader" }.')
param dataSourceSecrets array = []
@description('Who gets a message when the application needs attention.')
param alertEmail string

@description('True for the very first deployment, which leaves out the server: it cannot start before its database has users and tables.')
param firstDeployment bool = false

module network 'network.bicep' = {
  name: 'network'
  params: { name: name, location: location }
}

module monitor 'monitor.bicep' = {
  name: 'monitor'
  params: { name: name, location: location }
}

module data 'data.bicep' = {
  name: 'data'
  params: {
    name: name
    location: location
    subnetId: network.outputs.endpointSubnetId
    dnsZoneIds: network.outputs.dnsZoneIds
    sqlAdminGroupName: sqlAdminGroupName
    sqlAdminGroupId: sqlAdminGroupId
    logsId: monitor.outputs.logsId
  }
}

module compute 'compute.bicep' = {
  name: 'compute'
  params: {
    name: name
    location: location
    apiImage: apiImage
    scriptImage: scriptImage
    registryName: registryName
    entraTenantId: entraTenantId
    entraClientId: entraClientId
    analysisServicesClientId: analysisServicesClientId
    resultLock: resultLock
    withServer: !firstDeployment
    dataSources: dataSources
    dataSourceSecrets: dataSourceSecrets
    containerSubnetId: network.outputs.containerSubnetId
    functionSubnetId: network.outputs.functionSubnetId
    daxSubnetId: network.outputs.daxSubnetId
    storageName: data.outputs.storageName
    insightsName: monitor.outputs.insightsName
    logsId: monitor.outputs.logsId
    endpointSubnetId: network.outputs.endpointSubnetId
    dnsZoneIds: network.outputs.dnsZoneIds
    databaseServer: data.outputs.databaseServer
    databaseName: data.outputs.databaseName
  }
}

module alerts 'alerts.bicep' = if (!firstDeployment) {
  name: 'alerts'
  params: {
    name: name
    location: location
    logsId: monitor.outputs.logsId
    apiName: compute.outputs.apiName
    alertEmail: alertEmail
  }
}

@description('Add this address to the Azure Analysis Services firewall.')
output outboundIpAddress string = network.outputs.outboundIpAddress
output applicationHost string = compute.outputs.applicationHost
@description('Job that brings the database up to date. infra/deploy.sh starts it before it replaces the server.')
output schemaJobName string = compute.outputs.schemaJobName
output functionsApp string = compute.outputs.functionsApp
@description('Vault for the passwords of data sources.')
output functionsVault string = compute.outputs.functionsVault
output daxApp string = compute.outputs.daxApp
@description('Vault for the certificate of the Analysis Services principal.')
output daxVault string = compute.outputs.daxVault
