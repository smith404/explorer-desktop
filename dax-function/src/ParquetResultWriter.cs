// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
using System.Data;
using Parquet;
using Parquet.Schema;

namespace ExplorerDesktop.Dax;

/// <summary>Receives each finished file. The file is deleted afterwards.</summary>
public delegate Task PartSink(string name, string file);

/// <summary>Copies a file that the sink received before to a place on disk.</summary>
public delegate Task PartSource(string name, string file);

/// <summary>Writes rows as Parquet files of limited size, so disk and memory use stay flat for large results.</summary>
public sealed class ParquetResultWriter(string directory, int rowsPerPart, PartSink sink, PartSource stored)
{
    public const int DefaultRowsPerPart = 100_000;
    private const int DecimalPrecision = 38;
    private const int DecimalScale = 10;

    public async Task<Manifest> WriteAsync(IDataReader reader, CancellationToken cancellation)
    {
        ArgumentNullException.ThrowIfNull(reader);
        var names = ColumnNames.Friendly([.. Enumerable.Range(0, reader.FieldCount).Select(reader.GetName)]);
        var types = Enumerable.Range(0, reader.FieldCount).Select(i => Declared(reader.GetFieldType(i))).ToArray();
        var open = types.Select(t => t is null).ToArray();
        var parts = new List<Part>();
        var written = new List<List<Column>>();
        List<Column> columns;
        List<object?[]> rows;
        do
        {
            rows = ReadBatch(reader, cancellation);
            Widen(types, open, rows);
            columns = [.. names.Select((name, i) => new Column(name, types[i] ?? "STRING", DecimalScale))];
            if (rows.Count > 0 || parts.Count == 0)
            {
                parts.Add(await WritePartAsync(parts.Count, columns, rows, cancellation));
                written.Add(columns);
            }
        }
        while (rows.Count == rowsPerPart);

        for (var i = 0; i < parts.Count; i++)
        {
            if (!written[i].SequenceEqual(columns))
            {
                parts[i] = await RewritePartAsync(i, parts[i], written[i], columns, cancellation);
            }
        }

        return new Manifest(columns, parts);
    }

    private List<object?[]> ReadBatch(IDataReader reader, CancellationToken cancellation)
    {
        var rows = new List<object?[]>();
        while (rows.Count < rowsPerPart && reader.Read())
        {
            cancellation.ThrowIfCancellationRequested();
            var row = new object?[reader.FieldCount];
            for (var i = 0; i < row.Length; i++)
            {
                row[i] = reader.IsDBNull(i) ? null : reader.GetValue(i);
            }

            rows.Add(row);
        }

        return rows;
    }

    /// <summary>Analysis Services often reports a column as "object", so its values decide the type. Later rows can need a wider one.</summary>
    private static void Widen(string?[] types, bool[] open, List<object?[]> rows)
    {
        for (var i = 0; i < types.Length; i++)
        {
            if (open[i])
            {
                types[i] = rows.Select(r => r[i]).OfType<object>().Select(v => Kind(v.GetType())).Distinct().Aggregate(types[i], Combine);
            }
        }
    }

    private static string Combine(string? before, string next) => (before, next) switch
    {
        (null, _) => next,
        _ when before == next => next,
        ("LONG" or "DECIMAL" or "DOUBLE", "LONG" or "DECIMAL" or "DOUBLE") => before == "DOUBLE" || next == "DOUBLE" ? "DOUBLE" : "DECIMAL",
        _ => "STRING",
    };

    private static string? Declared(Type? type) => type is null || type == typeof(object) ? null : Kind(type);

    private static string Kind(Type type) => Type.GetTypeCode(type) switch
    {
        TypeCode.Boolean => "BOOLEAN",
        TypeCode.Byte or TypeCode.SByte or TypeCode.Int16 or TypeCode.UInt16 or TypeCode.Int32 or TypeCode.UInt32
            or TypeCode.Int64 => "LONG",
        TypeCode.Single or TypeCode.Double => "DOUBLE",
        TypeCode.Decimal => "DECIMAL",
        TypeCode.DateTime => "TIMESTAMP",
        _ => "STRING",
    };

    private async Task<Part> WritePartAsync(int index, List<Column> columns, List<object?[]> rows, CancellationToken cancellation)
    {
        var name = $"part-{index:D5}.parquet";
        var path = Path.Combine(directory, name);
        var fields = columns.Select(Field).ToArray();
        await using (var file = File.Create(path))
        {
            await using var writer = await ParquetWriter.CreateAsync(new ParquetSchema(fields), file, cancellationToken: cancellation);
            using var group = writer.CreateRowGroup();
            for (var i = 0; i < fields.Length; i++)
            {
                await WriteColumnAsync(group, fields[i], columns[i], rows, i, cancellation);
            }
        }

        var bytes = new FileInfo(path).Length;
        await sink(name, path);
        File.Delete(path);
        return new Part(name, rows.Count, bytes);
    }

    /// <summary>Gives an earlier part the types that later rows turned out to need.</summary>
    private async Task<Part> RewritePartAsync(int index, Part part, List<Column> before, List<Column> after, CancellationToken cancellation)
    {
        var file = Path.Combine(directory, "stored.parquet");
        await stored(part.Name, file);
        var rows = await ParquetResultReader.ReadAsync(file, before, cancellation);
        File.Delete(file);
        return await WritePartAsync(index, after, rows, cancellation);
    }

    /// <summary>No value stays no value, which is not the same as empty text.</summary>
    private static string? Text(object? value) => value switch
    {
        null => null,
        decimal number => number.ToString("0.############################", System.Globalization.CultureInfo.InvariantCulture),
        _ => Convert.ToString(value, System.Globalization.CultureInfo.InvariantCulture),
    };

    private static DataField Field(Column column) => column.Type switch
    {
        "LONG" => new DataField<long?>(column.Name),
        "DOUBLE" => new DataField<double?>(column.Name),
        "DECIMAL" => new DecimalDataField(column.Name, DecimalPrecision, DecimalScale, isNullable: true),
        "BOOLEAN" => new DataField<bool?>(column.Name),
        "TIMESTAMP" => new DateTimeDataField(column.Name, DateTimeFormat.Timestamp, isAdjustedToUTC: false, isNullable: true),
        _ => new DataField<string>(column.Name),
    };

    private static async Task WriteColumnAsync(
        ParquetRowGroupWriter group, DataField field, Column column, List<object?[]> rows, int index, CancellationToken cancellation)
    {
        var invariant = System.Globalization.CultureInfo.InvariantCulture;
        ReadOnlyMemory<T?> Values<T>(Func<object, T> convert) where T : struct =>
            rows.Select(r => r[index] is { } value ? convert(value) : (T?)null).ToArray();
        switch (column.Type)
        {
            case "LONG":
                await group.WriteAsync<long>(field, Values(v => Convert.ToInt64(v, invariant)), cancellationToken: cancellation);
                break;
            case "DOUBLE":
                await group.WriteAsync<double>(field, Values(v => Convert.ToDouble(v, invariant)), cancellationToken: cancellation);
                break;
            case "DECIMAL":
                await group.WriteAsync<decimal>(
                    field, Values(v => Math.Round(Convert.ToDecimal(v, invariant), DecimalScale)), cancellationToken: cancellation);
                break;
            case "BOOLEAN":
                await group.WriteAsync<bool>(field, Values(v => Convert.ToBoolean(v, invariant)), cancellationToken: cancellation);
                break;
            case "TIMESTAMP":
                await group.WriteAsync<DateTime>(field, Values(v => Convert.ToDateTime(v, invariant)), cancellationToken: cancellation);
                break;
            default:
                await group.WriteAsync(field, rows.Select(r => Text(r[index])!).ToArray());
                break;
        }
    }
}
