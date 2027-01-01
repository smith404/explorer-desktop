# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Local use only; Azure runs the packaged files directly.
FROM mcr.microsoft.com/azure-functions/java:4-java25@sha256:400a835374c93a1a95fefc1f888ed12683610d5a7e128d672ccbb0bff04f04a8
ENV AzureWebJobsScriptRoot=/home/site/wwwroot AzureFunctionsJobHost__Logging__Console__IsEnabled=true ASPNETCORE_URLS=http://+:8080 HOME=/tmp
COPY target/azure-functions/explorer-desktop-functions /home/site/wwwroot
USER 1654:1654
