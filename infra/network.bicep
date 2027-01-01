// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
param name string
param location string

// "environment()" keeps these right in every Azure cloud.
var zones = [
  'privatelink.blob.${environment().suffixes.storage}'
  'privatelink.queue.${environment().suffixes.storage}'
  'privatelink.table.${environment().suffixes.storage}'
  'privatelink${environment().suffixes.sqlServerHostname}'
  'privatelink.vaultcore.azure.net'
]

resource outboundIp 'Microsoft.Network/publicIPAddresses@2024-05-01' = {
  name: '${name}-outbound'
  location: location
  sku: { name: 'Standard' }
  properties: { publicIPAllocationMethod: 'Static' }
}

// Gives all outbound calls one fixed address, which Analysis Services can allow through its firewall.
resource nat 'Microsoft.Network/natGateways@2024-05-01' = {
  name: '${name}-nat'
  location: location
  sku: { name: 'Standard' }
  properties: { publicIpAddresses: [{ id: outboundIp.id }] }
}

resource network 'Microsoft.Network/virtualNetworks@2024-05-01' = {
  name: '${name}-vnet'
  location: location
  properties: {
    addressSpace: { addressPrefixes: ['10.40.0.0/20'] }
    subnets: [
      {
        name: 'endpoints'
        properties: { addressPrefix: '10.40.0.0/24', defaultOutboundAccess: false }
      }
      {
        name: 'containers'
        properties: {
          addressPrefix: '10.40.2.0/23'
          natGateway: { id: nat.id }
          delegations: [{ name: 'apps', properties: { serviceName: 'Microsoft.App/environments' } }]
        }
      }
      {
        name: 'functions'
        properties: {
          addressPrefix: '10.40.4.0/24'
          natGateway: { id: nat.id }
          delegations: [{ name: 'apps', properties: { serviceName: 'Microsoft.App/environments' } }]
        }
      }
      {
        name: 'dax'
        properties: {
          addressPrefix: '10.40.5.0/24'
          natGateway: { id: nat.id }
          delegations: [{ name: 'apps', properties: { serviceName: 'Microsoft.App/environments' } }]
        }
      }
    ]
  }
}

resource dns 'Microsoft.Network/privateDnsZones@2024-06-01' = [for zone in zones: {
  name: zone
  location: 'global'
}]

resource links 'Microsoft.Network/privateDnsZones/virtualNetworkLinks@2024-06-01' = [for (zone, i) in zones: {
  parent: dns[i]
  name: '${name}-link'
  location: 'global'
  properties: { registrationEnabled: false, virtualNetwork: { id: network.id } }
}]

output endpointSubnetId string = network.properties.subnets[0].id
output containerSubnetId string = network.properties.subnets[1].id
output functionSubnetId string = network.properties.subnets[2].id
output daxSubnetId string = network.properties.subnets[3].id
output dnsZoneIds object = {
  blob: dns[0].id
  queue: dns[1].id
  table: dns[2].id
  sqlServer: dns[3].id
  vault: dns[4].id
}
output outboundIpAddress string = outboundIp.properties.ipAddress
