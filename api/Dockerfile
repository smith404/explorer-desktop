# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Build from the repository root after local/build.sh
# DuckDB needs the C++ library, which the minimal Java image leaves out.
FROM mcr.microsoft.com/azurelinux/base/core:3.0@sha256:5004ab67cc14ef99c4689e2e96022e79703b485ea1b331ce767b6d400cbd8250 AS libraries
RUN tdnf install -y libstdc++ libgcc && tdnf clean all && mkdir /libs && cp -L /usr/lib/libstdc++.so.6 /usr/lib/libgcc_s.so.1 /libs/
FROM mcr.microsoft.com/openjdk/jdk:25-distroless@sha256:641fa6acfe837ae95cbca43e40079abb66cd3d4cae0738bc7130bd8d8ecbecfb
WORKDIR /app
COPY --from=libraries /libs/ /usr/lib/
COPY api/target/api.jar api/target/agent/applicationinsights-agent.jar ./
COPY web/dist/web/browser static
# The web libraries' licences ask for their notices to go along with every copy.
COPY web/dist/web/3rdpartylicenses.txt static/
ENV SPRING_WEB_RESOURCES_STATIC_LOCATIONS=file:/app/static/
USER 65532:65532
EXPOSE 8080
# The rest of the memory is for reading results, which happens outside the part that Java manages.
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-XX:MaxRAMPercentage=35", "-jar", "api.jar"]
