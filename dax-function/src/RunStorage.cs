// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
using System.Text.Json;
using Azure.Storage.Blobs;

namespace ExplorerDesktop.Dax;

/// <summary>What the function reads and writes in the storage account.</summary>
public interface IRunStorage
{
    Task<DaxRequest> RequestAsync(string path, CancellationToken cancellation);

    /// <summary>True once nobody wants the results of the run any more.</summary>
    Task<bool> IsCancelledAsync(string runId, CancellationToken cancellation);

    Task UploadAsync(string path, string file, CancellationToken cancellation);

    Task DownloadAsync(string path, string file, CancellationToken cancellation);

    /// <summary>Writing the manifest is what makes a result complete.</summary>
    Task CompleteAsync(string path, Manifest manifest, CancellationToken cancellation);
}

/// <summary>Uses the container that the Java services share.</summary>
public sealed class BlobRunStorage(BlobContainerClient container) : IRunStorage
{
    public async Task<DaxRequest> RequestAsync(string path, CancellationToken cancellation)
    {
        var content = await container.GetBlobClient($"{path}/request.json").DownloadContentAsync(cancellation);
        return content.Value.Content.ToObjectFromJson<DaxRequest>(DaxQueryFunction.Json) ?? throw new InvalidOperationException("Empty DAX request");
    }

    public async Task<bool> IsCancelledAsync(string runId, CancellationToken cancellation) =>
        await container.GetBlobClient($"runs/{runId}/cancelled").ExistsAsync(cancellation);

    public Task UploadAsync(string path, string file, CancellationToken cancellation) =>
        container.GetBlobClient(path).UploadAsync(file, overwrite: true, cancellation);

    public Task DownloadAsync(string path, string file, CancellationToken cancellation) =>
        container.GetBlobClient(path).DownloadToAsync(file, cancellation);

    public Task CompleteAsync(string path, Manifest manifest, CancellationToken cancellation) =>
        container.GetBlobClient($"{path}/manifest.json")
            .UploadAsync(BinaryData.FromString(JsonSerializer.Serialize(manifest, DaxQueryFunction.Json)), overwrite: true, cancellation);
}
