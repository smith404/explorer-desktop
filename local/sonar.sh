#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Looks for SonarQube issues in everything, with a server that only lives as long as this script. Any open issue or security hotspot is a failure.
# Needs the results of the Java and web tests: ./local/mvn.sh -T1C package and ./local/npm.sh test
set -euo pipefail
source "$(dirname "$0")/_run.sh"
cd "$ROOT"
HOST=http://localhost:9000
WORK="$(mktemp -d)"
SERVER="$(docker run -d --rm -p 127.0.0.1:9000:9000 -e SONAR_ES_BOOTSTRAP_CHECKS_DISABLE=true "$(image sonarqube)")"
trap 'docker rm -f -v "$SERVER" > /dev/null; rm -rf "$WORK"' EXIT

for _ in $(seq 120); do
  if curl -fsS "$HOST/api/system/status" 2> /dev/null | grep -q '"UP"'; then break; fi
  sleep 2
done
# The first password of every new server. Nobody else can reach this one.
TOKEN="$(curl -fsS -u admin:admin -X POST "$HOST/api/user_tokens/generate?name=scan" | sed 's/.*"token":"\([^"]*\)".*/\1/')"

main() {
  docker run --rm --network host -u "$(id -u):$(id -g)" -e SONAR_TOKEN="$TOKEN" -e SONAR_USER_HOME=/tmp/.sonar -v "$ROOT:/usr/src" \
    "$(image sonar-scanner)" -Dsonar.host.url="$HOST" -Dsonar.qualitygate.wait=true -Dsonar.working.directory=/tmp/work
}
# The scanner for .NET has to watch the build, so all of it happens in one container.
dax() {
  run_tool dotnet dax-function bash -euc '
    dotnet tool restore
    dotnet sonarscanner begin /k:explorer-desktop-dax "/n:Explorer Desktop DAX" /d:sonar.host.url="$1" /d:sonar.token="$2" \
      /d:sonar.qualitygate.wait=true /d:sonar.scanner.scanAll=false "/d:sonar.cs.opencover.reportsPaths=**/coverage.opencover.xml"
    dotnet build --no-incremental
    dotnet test --no-build --collect "XPlat Code Coverage;Format=opencover"
    dotnet sonarscanner end /d:sonar.token="$2"' dax "$HOST" "$TOKEN"
}
main > "$WORK/main.log" 2>&1 & first=$!
dax > "$WORK/dax.log" 2>&1 & second=$!
failed=0
wait "$first" || { failed=1; tail -30 "$WORK/main.log"; }
wait "$second" || { failed=1; tail -30 "$WORK/dax.log"; }

# The quality gate only looks at new code, and here everything counts.
for project in explorer-desktop explorer-desktop-dax; do
  curl -fsS -u "$TOKEN:" "$HOST/api/issues/search?components=$project&resolved=false&ps=500" > "$WORK/issues.json" || { echo "$project was not scanned"; failed=1; continue; }
  curl -fsS -u "$TOKEN:" "$HOST/api/hotspots/search?project=$project&status=TO_REVIEW&ps=500" > "$WORK/hotspots.json"
  curl -fsS -u "$TOKEN:" "$HOST/api/measures/component?component=$project&metricKeys=coverage" > "$WORK/measures.json"
  python3 local/sonar_report.py "$project" "$WORK" || failed=1
done
exit "$failed"
