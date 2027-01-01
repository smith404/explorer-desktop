// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
using System.Globalization;
using Azure.Identity;
using Azure.Storage.Blobs;
using ExplorerDesktop.Dax;
using Microsoft.Azure.Functions.Worker.Builder;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Hosting;

var builder = FunctionsApplication.CreateBuilder(args);

builder.Services.AddSingleton(_ =>
{
    var connection = Environment.GetEnvironmentVariable("AppStorage");
    var service = string.IsNullOrEmpty(connection)
        ? new BlobServiceClient(new Uri(Setting.Require("AppStorage__blobServiceUri")), new DefaultAzureCredential())
        : new BlobServiceClient(connection);
    return service.GetBlobContainerClient("results");
});
builder.Services.AddSingleton<IRunStorage, BlobRunStorage>();
builder.Services.AddSingleton(TimeProvider.System);

builder.Services.AddSingleton<IDaxSource>(_ =>
{
    var recordings = Environment.GetEnvironmentVariable("DAX_RECORDINGS");
    if (string.IsNullOrEmpty(recordings))
    {
        return AnalysisServicesSource.FromEnvironment();
    }

    if (!string.IsNullOrEmpty(Environment.GetEnvironmentVariable("WEBSITE_INSTANCE_ID")))
    {
        throw new InvalidOperationException("Recorded DAX results are for local development and must not be used in Azure");
    }

    var delay = int.Parse(Environment.GetEnvironmentVariable("DAX_RECORDING_DELAY_SECONDS") ?? "0", CultureInfo.InvariantCulture);
    return new RecordedSource(recordings, TimeSpan.FromSeconds(delay));
});

await builder.Build().RunAsync();
