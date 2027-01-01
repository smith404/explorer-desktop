// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
namespace ExplorerDesktop.Dax;

/// <summary>
/// Analysis Services runs commands that change or delete models through the same call as queries, so only text that
/// starts as a DAX query is sent to it.
/// </summary>
public static class DaxText
{
    private static readonly string[] Starts = ["EVALUATE", "DEFINE"];

    public static void RequireQuery(string text)
    {
        ArgumentNullException.ThrowIfNull(text);
        var start = SkipComments(text);
        if (!Starts.Any(word => StartsWith(text, start, word)))
        {
            throw new DaxStepException("A DAX step can only read. Start it with EVALUATE or DEFINE.");
        }
    }

    private static bool StartsWith(string text, int start, string word) =>
        string.Compare(text, start, word, 0, word.Length, StringComparison.OrdinalIgnoreCase) == 0
        && (start + word.Length == text.Length || !(char.IsLetterOrDigit(text[start + word.Length]) || text[start + word.Length] == '_'));

    private static int SkipComments(string text)
    {
        var position = 0;
        while (position < text.Length)
        {
            if (char.IsWhiteSpace(text[position]))
            {
                position++;
            }
            else if (At(text, position, "--") || At(text, position, "//"))
            {
                position = After(text, position, "\n");
            }
            else if (At(text, position, "/*"))
            {
                position = After(text, position + 2, "*/");
            }
            else
            {
                break;
            }
        }

        return position;
    }

    private static bool At(string text, int position, string mark) => string.CompareOrdinal(text, position, mark, 0, mark.Length) == 0;

    private static int After(string text, int position, string mark)
    {
        var end = text.IndexOf(mark, position, StringComparison.Ordinal);
        return end < 0 ? text.Length : end + mark.Length;
    }
}
