// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
using System.Data;
using System.Globalization;
using Azure.Core;
using Azure.Identity;
using Microsoft.AnalysisServices.AdomdClient;

namespace ExplorerDesktop.Dax;

/// <summary>Runs a DAX query and passes its rows to a reader.</summary>
public interface IDaxSource
{
    Task<T> QueryAsync<T>(DaxRequest request, Func<IDataReader, Task<T>> read, CancellationToken cancellation);
}

/// <summary>Queries Azure Analysis Services as a service principal; the service does not accept managed identities.</summary>
public sealed class AnalysisServicesSource(TokenCredential credential, TimeSpan timeout) : IDaxSource
{
    private static readonly string[] DateFormats = ["yyyy-MM-dd", "yyyy-MM-dd'T'HH:mm:ss"];
    private static readonly TokenRequestContext Scope = new(["https://*.asazure.windows.net/.default"]);

    public static AnalysisServicesSource FromEnvironment()
    {
        var certificate = System.Security.Cryptography.X509Certificates.X509CertificateLoader.LoadPkcs12(
            Convert.FromBase64String(Setting.Require("AAS_CERTIFICATE")), null);
        return new AnalysisServicesSource(
            new ClientCertificateCredential(Setting.Require("AAS_TENANT_ID"), Setting.Require("AAS_CLIENT_ID"), certificate),
            TimeSpan.FromHours(2));
    }

    public async Task<T> QueryAsync<T>(DaxRequest request, Func<IDataReader, Task<T>> read, CancellationToken cancellation)
    {
        ArgumentNullException.ThrowIfNull(request);
        ArgumentNullException.ThrowIfNull(read);
        try
        {
            using var connection = new AdomdConnection(ConnectionString(request.Server, request.Database));
            // Tokens last about an hour, so a long query needs a fresh one part-way through.
            connection.AccessToken = Token();
            connection.OnAccessTokenExpired = _ => Token();
            connection.Open();
            using var command = new AdomdCommand(request.Query, connection) { CommandTimeout = (int)timeout.TotalSeconds };
            foreach (var parameter in request.Parameters)
            {
                command.Parameters.Add(new AdomdParameter(parameter.Name, ToValue(parameter)));
            }

            await using var registration = cancellation.Register(command.Cancel);
            using var reader = command.ExecuteReader();
            return await read(reader);
        }
        catch (AdomdErrorResponseException e)
        {
            throw new DaxStepException("The query failed", e.Message, e);
        }
    }

    private Microsoft.AnalysisServices.AccessToken Token()
    {
        var token = credential.GetToken(Scope, CancellationToken.None);
        return new Microsoft.AnalysisServices.AccessToken(token.Token, token.ExpiresOn);
    }

    internal static string ConnectionString(string server, string database)
    {
        // The builder quotes values, so a server or model name cannot add other settings.
        var builder = new System.Data.Common.DbConnectionStringBuilder
        {
            ["Data Source"] = server,
            ["Initial Catalog"] = database,
        };
        return builder.ConnectionString;
    }

    internal static object ToValue(DaxParameter parameter)
    {
        if (parameter.Value is null)
        {
            return DBNull.Value;
        }

        var invariant = CultureInfo.InvariantCulture;
        return parameter.Type switch
        {
            "INTEGER" => long.Parse(parameter.Value, invariant),
            "DECIMAL" => decimal.Parse(parameter.Value, invariant),
            "DATE" => DateTime.ParseExact(parameter.Value, DateFormats, invariant, DateTimeStyles.None),
            "BOOLEAN" => bool.Parse(parameter.Value),
            _ => parameter.Value,
        };
    }
}

/// <summary>
/// Stands in for Analysis Services during local development. Returns <c>{model}.csv</c>, whose headings are
/// <c>name:type</c>. The query text is not run.
/// </summary>
public sealed class RecordedSource(string directory, TimeSpan delay) : IDaxSource
{
    public async Task<T> QueryAsync<T>(DaxRequest request, Func<IDataReader, Task<T>> read, CancellationToken cancellation)
    {
        ArgumentNullException.ThrowIfNull(request);
        ArgumentNullException.ThrowIfNull(read);
        var file = Directory.EnumerateFiles(directory, "*.csv")
            .FirstOrDefault(f => string.Equals(Path.GetFileNameWithoutExtension(f), request.Database, StringComparison.OrdinalIgnoreCase))
            ?? throw new DaxStepException("There is no recorded result for this model", $"Model '{request.Database}'");
        await Task.Delay(delay, cancellation);
        using var table = Load(await File.ReadAllLinesAsync(file, cancellation));
        using var reader = table.CreateDataReader();
        return await read(reader);
    }

    private static DataTable Load(string[] lines)
    {
        var table = new DataTable { Locale = CultureInfo.InvariantCulture };
        foreach (var heading in lines[0].Split(','))
        {
            var split = heading.LastIndexOf(':');
            table.Columns.Add(heading[..split], heading[(split + 1)..] switch
            {
                "long" => typeof(long),
                "double" => typeof(double),
                "decimal" => typeof(decimal),
                "date" => typeof(DateTime),
                "bool" => typeof(bool),
                _ => typeof(string),
            });
        }

        foreach (var line in lines.Skip(1).Where(l => l.Length > 0))
        {
            table.Rows.Add([.. line.Split(',').Select(v => v.Length == 0 ? (object)DBNull.Value : v)]);
        }

        return table;
    }
}

/// <summary>Reads application settings.</summary>
public static class Setting
{
    public static string Require(string name) =>
        Environment.GetEnvironmentVariable(name) is { Length: > 0 } value
            ? value
            : throw new InvalidOperationException($"Application setting {name} is missing");
}
