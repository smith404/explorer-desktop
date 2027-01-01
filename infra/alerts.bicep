// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
// Tells someone when the application needs attention.
param name string
param location string
param logsId string
param apiName string
@description('Who gets the messages.')
param alertEmail string

resource api 'Microsoft.App/containerApps@2025-01-01' existing = { name: apiName }

resource people 'Microsoft.Insights/actionGroups@2023-01-01' = {
  name: '${name}-operators'
  location: 'global'
  properties: {
    groupShortName: take(name, 12)
    enabled: true
    emailReceivers: [{ name: 'operators', emailAddress: alertEmail, useCommonAlertSchema: true }]
  }
}

// The functions begin a message with "[attention]" when a run was stuck, or when a message failed so often that it was put aside.
var logAlerts = [
  { key: 'attention', about: 'A run was stuck, or a message could not be handled', severity: 2, minutes: 5, above: 0, query: 'AppTraces | where Message contains "[attention]"' }
  { key: 'errors', about: 'More than ten errors in 15 minutes', severity: 2, minutes: 15, above: 10, query: 'union AppExceptions, (AppTraces | where SeverityLevel >= 3)' }
  { key: 'refused', about: 'Someone failed to sign in to the database several times', severity: 2, minutes: 15, above: 5, query: 'AzureDiagnostics | where Category == "SQLSecurityAuditEvents" and action_name_s contains "AUTHENTICATION FAILED"' }
]

resource found 'Microsoft.Insights/scheduledQueryRules@2023-12-01' = [for item in logAlerts: {
  name: '${name}-${item.key}'
  location: location
  kind: 'LogAlert'
  properties: {
    displayName: 'Explorer Desktop: ${item.about}'
    severity: item.severity
    enabled: true
    scopes: [logsId]
    evaluationFrequency: 'PT${item.minutes}M'
    windowSize: 'PT${item.minutes}M'
    // A new workspace has no data yet, and some of its columns only appear with the first row.
    skipQueryValidation: true
    criteria: { allOf: [{ query: item.query, timeAggregation: 'Count', operator: 'GreaterThan', threshold: item.above }] }
    actions: { actionGroups: [people.id] }
  }
}]

resource restarts 'Microsoft.Insights/metricAlerts@2018-03-01' = {
  name: '${name}-restarts'
  location: 'global'
  properties: {
    description: 'Explorer Desktop: the server keeps restarting'
    severity: 1
    enabled: true
    scopes: [api.id]
    evaluationFrequency: 'PT5M'
    windowSize: 'PT15M'
    criteria: {
      'odata.type': 'Microsoft.Azure.Monitor.SingleResourceMultipleMetricCriteria'
      allOf: [{ name: 'restarts', criterionType: 'StaticThresholdCriterion', metricName: 'RestartCount', timeAggregation: 'Maximum', operator: 'GreaterThan', threshold: 3 }]
    }
    actions: [{ actionGroupId: people.id }]
  }
}
