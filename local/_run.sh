# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Shared helper: run a build tool in a container as the current user, with caches kept in ./.cache
# shellcheck shell=bash
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mkdir -p "$ROOT/.cache/home"
image() { # name of a tool in local/Dockerfile
  awk -v name="$1" '$1 == "FROM" && $4 == name { print $2; found = 1 } END { exit !found }' "$ROOT/local/Dockerfile"
}
run_tool() { # tool workdir command...
  local image dir="$2"
  image="$(image "$1")"; shift 2
  docker run --rm --init --network host \
    --user "$(id -u):$(id -g)" --group-add "$(stat -c %g /var/run/docker.sock)" \
    -v /var/run/docker.sock:/var/run/docker.sock \
    -v "$ROOT:$ROOT" -w "$ROOT/$dir" \
    -e HOME="$ROOT/.cache/home" -e MAVEN_CONFIG="$ROOT/.cache/home/.m2" -e MAVEN_OPTS="-Duser.home=$ROOT/.cache/home" \
    -e DOTNET_CLI_TELEMETRY_OPTOUT=1 -e DOTNET_NOLOGO=1 -e NG_CLI_ANALYTICS=false \
    "$image" "$@"
}
