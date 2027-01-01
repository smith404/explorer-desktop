// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
// Makes services without public access reachable from the virtual network.
param location string
param subnetId string
param dnsZoneIds object
@description('Each has name, target (a resource id) and group, such as blob or vault, which is also the key of its DNS zone.')
param endpoints array

resource privateEndpoints 'Microsoft.Network/privateEndpoints@2024-05-01' = [for item in endpoints: {
  name: item.name
  location: location
  properties: {
    subnet: { id: subnetId }
    privateLinkServiceConnections: [
      { name: item.group, properties: { privateLinkServiceId: item.target, groupIds: [item.group] } }
    ]
  }
}]

resource dnsGroups 'Microsoft.Network/privateEndpoints/privateDnsZoneGroups@2024-05-01' = [for (item, i) in endpoints: {
  parent: privateEndpoints[i]
  name: 'default'
  properties: { privateDnsZoneConfigs: [{ name: item.group, properties: { privateDnsZoneId: dnsZoneIds[item.group] } }] }
}]
