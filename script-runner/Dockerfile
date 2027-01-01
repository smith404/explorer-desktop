# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# DuckDB needs the C++ library, which the minimal Java image leaves out.
FROM mcr.microsoft.com/azurelinux/base/core:3.0@sha256:3d80808f5246bec33b0ba1c13c11ae5639fb322520b4781a8ca8e061e3817cf9 AS libraries
RUN tdnf install -y libstdc++ libgcc && tdnf clean all && mkdir /libs && cp -L /usr/lib/libstdc++.so.6 /usr/lib/libgcc_s.so.1 /libs/
FROM mcr.microsoft.com/openjdk/jdk:25-distroless@sha256:641fa6acfe837ae95cbca43e40079abb66cd3d4cae0738bc7130bd8d8ecbecfb
WORKDIR /app
COPY --from=libraries /libs/ /usr/lib/
COPY target/lib lib
COPY target/script-runner.jar .
USER 65532:65532
EXPOSE 8080
ENTRYPOINT ["java", "-Xmx128m", "-cp", "/app/script-runner.jar:/app/lib/*", "com.explorerdesktop.script.ScriptServer"]
