// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
namespace ExplorerDesktop.Dax;

/// <summary>Turns DAX labels such as <c>Sales[Amount]</c> into short, unique names.</summary>
public static class ColumnNames
{
    public static IReadOnlyList<string> Friendly(IReadOnlyList<string> labels)
    {
        var shortNames = labels.Select(Short).ToList();
        var used = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var names = new List<string>(labels.Count);
        for (var i = 0; i < labels.Count; i++)
        {
            // When two tables have the same column, keep the table name to tell them apart.
            var clash = shortNames.Count(n => string.Equals(n, shortNames[i], StringComparison.OrdinalIgnoreCase)) > 1;
            var start = clash ? Qualified(labels[i], shortNames[i]) : shortNames[i];
            var name = start;
            for (var n = 2; !used.Add(name); n++)
            {
                name = $"{start}_{n}";
            }

            names.Add(name);
        }

        return names;
    }

    private static string Short(string label)
    {
        var open = label.IndexOf('[', StringComparison.Ordinal);
        var name = open >= 0 && label.EndsWith(']') ? label[(open + 1)..^1] : label;
        return string.IsNullOrWhiteSpace(name) ? "column" : name;
    }

    private static string Qualified(string label, string shortName)
    {
        var open = label.IndexOf('[', StringComparison.Ordinal);
        return open > 0 ? $"{label[..open].Trim('\'')}_{shortName}" : shortName;
    }
}
