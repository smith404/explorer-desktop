# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Local use only; Azure runs the packaged files directly.
FROM mcr.microsoft.com/dotnet/sdk:11.0@sha256:d50f6bd1a60bcc7a16eb0ea542e5663a7ddba5308a35f106c53e5c4465873831 AS build
WORKDIR /build
COPY Directory.Build.props ./
COPY src/DaxFunction.csproj src/packages.lock.json src/
RUN dotnet restore src --locked-mode
COPY src src
RUN dotnet publish src -c Release -o /out
FROM mcr.microsoft.com/azure-functions/dotnet-isolated:4-dotnet-isolated10.0@sha256:22116d559eddcff06e0e2e42e2db83016bc6db6ffa3031b133ce377973db262d
ENV AzureWebJobsScriptRoot=/home/site/wwwroot AzureFunctionsJobHost__Logging__Console__IsEnabled=true ASPNETCORE_URLS=http://+:8080 HOME=/tmp
COPY --from=build /out /home/site/wwwroot
USER 1654:1654
