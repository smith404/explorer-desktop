# Writing tools and content for Explorer Desktop

Explorer Desktop lets people build small analysis applications, called tools, and write help for them. This file explains how to create or change tools, shared lists, guides, articles, question and answer guides, links and tours as **package files**, outside the application. It is written for AI coding agents and works for people too.

## How to work

1. To change something, start from its exported package. Keep `id`, `version` and `revision` as they are. To create something, write a new package without them.
2. Edit the JSON. Long texts (`code`, `body`, `text`) can be a string or a list of lines. Prefer a list of lines.
3. Give the file to an admin, who opens **Import and export**, checks it and imports it. **Copy the messages** there gives you every error and problem to fix.
4. An import only makes a version in development, or the draft of a page. An admin moves a tool to test and then to production, or publishes the page.

Rules:

- You cannot see the databases, and neither can the application's server. **Ask the admin for table names, column names and types.** Do not guess them.
- Use only the data sources and shared lists named below, or lists that you put in the same package. A list must be in test before a tool that uses it can be tested.
- Never put passwords, keys or personal data in a package.
- Queries can only read. Accounts that can write are refused, and nothing is committed.
{{LIMITS}}
## Data sources here

{{DATA_SOURCES}}

## Shared lists here

{{LISTS}}

## A package

```json
{
  "format": "explorer-desktop",
  "formatVersion": 1,
  "items": [
    {
      "kind": "LIST",
      "name": "Example regions",
      "description": "Regions that holdings belong to",
      "definition": {
        "schemaVersion": 1,
        "list": { "items": [{ "value": "EU", "label": "Europe" }, { "value": "AS", "label": "Asia" }] }
      }
    },
    {
      "kind": "TOOL",
      "name": "Example exposure by country",
      "description": "Total exposure for the regions you choose",
      "definition": {
        "schemaVersion": 1,
        "retention": { "days": 366 },
        "inputs": [
          { "name": "cob_date", "label": "Close of business", "type": "DATE", "required": true },
          { "name": "regions", "label": "Regions", "type": "TEXT", "multiple": true, "list": "Example regions", "help": "None means all" },
          { "name": "smallest", "label": "Smallest share, %", "type": "INTEGER", "defaultValue": "1", "min": 0, "max": 100 }
        ],
        "steps": [
          {
            "id": "totals", "type": "SQL", "connection": "sales",
            "code": [
              "SELECT country, SUM(exposure) AS exposure",
              "FROM holding",
              "WHERE cob_date = {{ cob_date }}",
              "{% if regions %} AND region IN ({{ regions }}) {% endif %}",
              "GROUP BY country"
            ]
          },
          {
            "id": "shares", "type": "SCRIPT", "dependsOn": ["totals"],
            "code": [
              "def all = rows('totals')",
              "def total = all.sum { it.exposure } ?: 1G",
              "all.each { row ->",
              "    def share = 100 * row.exposure / total",
              "    if (share >= inputs.smallest) { emit(country: row.country, exposure: row.exposure, share: share) }",
              "}"
            ]
          }
        ],
        "page": {
          "widgets": [
            { "id": "date", "type": "INPUT", "input": "cob_date", "x": 0, "y": 0, "w": 4, "h": 2 },
            { "id": "regions", "type": "INPUT", "input": "regions", "x": 4, "y": 0, "w": 4, "h": 2 },
            { "id": "smallest", "type": "INPUT", "input": "smallest", "x": 8, "y": 0, "w": 4, "h": 2 },
            { "id": "run", "type": "RUN", "title": "Show exposure", "x": 0, "y": 2, "w": 12, "h": 2 },
            { "id": "chart", "type": "CHART", "step": "shares", "title": "Exposure by country", "x": 0, "y": 4, "w": 7, "h": 9,
              "options": { "kind": "bar", "x": "country", "y": ["exposure"], "order": "largest", "horizontal": true, "click": "filter" } },
            { "id": "grid", "type": "GRID", "step": "shares", "title": "Figures", "x": 7, "y": 4, "w": 5, "h": 9 }
          ]
        }
      }
    },
    {
      "kind": "GUIDE",
      "content": {
        "title": "Example: how to read exposure by country",
        "description": "What the chart and figures mean",
        "keywords": "concentration country",
        "body": [
          "<p>The chart shows the largest countries first.</p>",
          "<div class=\"callout tip\"><p>Click a bar to see only that country in the grid.</p></div>",
          "<h2>Steps</h2>",
          "<ol><li><p>Choose a business date.</p></li><li><p>Press <strong>Show exposure</strong>.</p></li></ol>"
        ]
      }
    },
    {
      "kind": "QUESTIONS",
      "content": {
        "title": "Example: which tool do I need?",
        "description": "Answer a few questions to find the right tool",
        "questions": {
          "steps": [
            { "id": "aim", "type": "QUESTION", "title": "What do you want to know?", "answers": [
              { "id": "size", "label": "How large our exposure is", "next": "detail" },
              { "id": "loss", "label": "What we could lose", "next": "detail" }] },
            { "id": "detail", "type": "QUESTION", "title": "How much detail do you need?",
              "answers": [{ "id": "country", "label": "Countries" }, { "id": "holding", "label": "Single holdings" }],
              "rules": [{ "when": [{ "question": "aim", "answers": ["loss"] }, { "question": "detail", "answers": ["holding"] }], "next": "ask" }],
              "next": "exposure" },
            { "id": "exposure", "type": "RESULT", "title": "Use Example exposure by country", "text": "<p>It shows each country's share.</p>" },
            { "id": "ask", "type": "RESULT", "title": "Ask the risk team", "text": "<p>No tool shows expected loss for single holdings yet.</p>" }
          ]
        }
      }
    }
  ]
}
```

## Inputs

- Each input has a `name` that steps use. `label` is what people see.
- With `list`, people choose from a shared list. With `parent` as well, choosing values in the parent narrows this list by its `group`.
- A `TABLE` input has one row for each value chosen in its `parent`, which must be an input with `multiple`. Each row has `key` and the `columns` you define. Use it for things like a number of notches for each country.

## Steps

A step reads the results of the steps in its `dependsOn`. Steps that do not depend on each other run at the same time. Each step's result is stored and can be shown on the page.

### SQL and DAX

`code` is a template. Values are sent separately as parameters, so **never put quotes around `{{ }}`**.

| Write | To |
|---|---|
| `{{ name }}` | Use one value |
| `IN ({{ names }})` in SQL, `IN {{{ names }}}` in DAX | Use several values |
| `{{ name | column }}`, `{{ name | table }}` | Let a choice name a column or table. The input must use a shared list |
| `{% if name %} … {% elsif other %} … {% else %} … {% endif %}` | Include a part only when something is chosen. `unless` is the opposite |
| `{% if top > 5 and countries contains 'IT' %}` | Compare with `==`, `!=`, `<`, `>`, `<=`, `>=` and `contains` |
| `{% for n in notches %} … {{ n.key }} … {{ n.notch }} … {% endfor %}` | Repeat a part. `forloop.first`, `forloop.last` and `forloop.index` say where it is |
| `{% assign x = value %}`, `name.size`, `.first`, `.last`, `{{ name | default: 0 }}` | Other helpers |
| `JOIN {{ step }} AS s ON s.code = h.code` | Use an earlier step's rows as a table in SQL, up to 50,000 rows |
| `IN ({{ step.code }})` in SQL, `IN {{{ step.code }}}` in DAX | Use one column of an earlier step |
| `{{{ step }}}` in DAX | Use all columns of an earlier step. A DAX query can use up to 2,000 values |

SQL is T-SQL and must be a query that returns rows. DAX must start with `EVALUATE` or `DEFINE`. Give every column a name. A step can run for a long time, so return totals and not raw rows where that is enough.

### SCRIPT

`code` is Groovy. It cannot reach databases, files or the network.

- `rows('step')` returns a small result as a list of maps.
- `eachRow('step') { row -> }` reads a large result one row at a time.
- `emit(name: value, other: value)` adds a row to this step's result. Emit at least one row, with the same columns each time.
- `inputs.name` is what the user chose: text, a number, `true` or `false`, or a list. A date is text such as `'2026-01-31'`. A table is a list of maps with `key` and its columns. An input that was left empty is `null` or an empty list, so check for that before calculating.
- Decimal numbers from SQL are `BigDecimal`. Write constants such as `1G` or `0.5` to stay exact.

### STORAGE and LIST

- `STORAGE` reads one file. `code` is its path, which can hold inputs in single braces, such as `positions/{cob_date}.csv`. Set `format`.
- `LIST` gives the values of a shared list to later steps. `code` is the name of the list. The columns are `value`, `label` and `group`.

### DOCUMENT

A `DOCUMENT` step makes a Word, Excel or PDF file for people to download. It comes last: no other step can read it.

- `code` is the name of the file without its ending, such as `Exposure {{ cob_date }}`. `dependsOn` lists the steps whose results it shows, with up to 50,000 rows each.
- The template is a `.docx` or `.xlsx` file. Put it in the item's `files` by the id of the step, as `"report": "data:application/octet-stream;base64,…"`. The import fills in `template`. Without `files`, the step keeps the template it has.
- Tags are typed into the text of the file. They are the same as in queries, with every value written as it should look: `{{ cob_date | format: 'd MMMM yyyy' }}`, `{{ totals.exposure | format: '#,##0.00' }}`, `{{ holdings.exposure | sum }}`.
- To repeat a row of a table, put `{% for h in holdings %}` in its first cell and `{% endfor %}` in its last, with tags such as `{{ h.name }}` between them. To repeat or leave out paragraphs, put each of the two tags in a paragraph of its own.
- In Excel, a cell with only one value keeps it as a number or date, in the format of the cell. Formulas, charts, tables, names and conditional formats that cover a repeated row grow with it.
- Macros, links to other files, PivotTables and embedded objects are refused.
- For a PDF, leave out the template and give the step a `layout`. Its `blocks` follow each other down the page:

```json
"layout": {
  "paper": "A4", "landscape": false, "footer": "Internal",
  "blocks": [
    { "type": "HEADING", "text": "Exposure on {{ cob_date | format: 'd MMMM yyyy' }}" },
    { "type": "FIGURES", "figures": [{ "label": "Total", "text": "{{ totals.exposure | sum | format: '#,##0' }}" }] },
    { "type": "CHART", "text": "By country", "step": "totals", "chart": { "kind": "BAR", "x": "country", "y": ["exposure"], "horizontal": true } },
    { "type": "TABLE", "step": "totals", "columns": [{ "name": "country", "label": "Country" }, { "name": "exposure", "format": "#,##0.00", "total": true }] }
  ]
}
```

- Rows keep the order of the step. A bar chart shows the first 40 names, so sort the largest first.

## Page

The page is a grid 12 columns wide with rows 40 pixels high. `x` and `y` count from 0. Widgets in the same place cannot overlap.

- Put inputs at the top, then a `RUN` button, then results. An input needs about 3 columns and 2 rows, a `TABLE` input 6 rows, a chart 9 or 10 rows, a figure 3 rows.
- A `DOWNLOAD` is the button for the document of a `DOCUMENT` step, and needs 3 columns and 2 rows. Without a page, the button is shown by itself.
- For a range, use two inputs, such as `from_date` and `to_date`.
- Keep what people choose (`INPUT`, `RUN`, `RESET`) apart from what they get back (`GRID`, `CHART`, `FIGURE`, `LIMITS`, `DOWNLOAD`): above it, beside it in its own `PANEL`, or on another tab.
- `PANEL` and `TABS` hold other widgets. Those have `parent` set, and positions inside it, which again has 12 columns. Make the container one row higher than what it holds.
- Every required input must be on the page or have a `defaultValue`. The page needs one `RUN`.
- A click on a chart or grid with `"click": "filter"` limits every other result that has a column of the same name.

## Limits

`limits` in the definition says what every run is checked against, such as the most exposure to one country, or that there is at least one row. Each has a `name`, the `step` whose result is checked, a `calculation` of a `column`, a `rule` and a `limit`. `by` checks each value of a column by itself. `warning` says from where a value is close to the limit.

```json
"limits": [
  { "name": "Exposure per country", "step": "exposure", "by": "country", "calculation": "SUM", "column": "exposure", "rule": "AT_MOST", "limit": 5000000, "warning": 4500000 },
  { "name": "There are trades", "step": "exposure", "calculation": "COUNT", "column": "country", "rule": "AT_LEAST", "limit": 1 }
]
```

A breached limit does not stop the run. It is marked in the list of runs, on the run and in the message that it has finished. A `LIMITS` widget shows the results on the page, and needs 6 columns and 4 rows.

People can make their own runs private. If others must always be able to see every run, such as when limits are official, set `"privateRuns": false` in the definition.

Every tool says how long its results are kept: `"retention": { "days": 366 }`, counted from the end of a run. With `"locked": true`, nobody can change or delete results of runs in production before then, not even an administrator. That cannot be undone, and results are paid for until they are deleted. Ask the person how long results are needed and whether they must be locked, instead of choosing it yourself.

## Guides and articles

`body` is HTML and starts with a tag. Markdown is refused. Use only this HTML, so that people can go on editing the page visually:

- `p`, `h2`, `h3`, `ul`, `ol`, `li`, `strong`, `em`, `u`, `s`, `mark`, `code`, `blockquote`, `pre`, `hr`, `br`, `a`
- `table` with `tr`, `th` and `td`
- `<div class="callout note"><p>…</p></div>`, or `tip` or `warning`, for a coloured box
- `<details><summary>Title</summary><div data-type="detailsContent"><p>…</p></div></details>` for a part that opens when clicked
- `<a class="button" href="/tools/ID">Open the tool</a>` for a link that looks like a button
- `<img src="image:NAME" alt="What it shows">`, with `class="small"` or `class="medium"` to make it smaller. Put the picture in the item's `images` as `"NAME": "data:image/png;base64,…"`

Scripts, styles, forms and embedded pages are removed. Links inside the application are paths, such as `/tools/ID`, `/content/ID` or `/help`.

The `text` of a question, a result or a tour stop is HTML in the same way.

Write for busy people: say what the page helps with, number the steps, and use the words people see on the screen.

## Question and answer guides

People answer one question at a time until they reach a `RESULT`. After an answer, the next step is the first of these that applies:

1. The first of the question's `rules` whose conditions are all true. Conditions can look at the answers to any earlier question, and at this one.
2. The `next` of the chosen answer.
3. The `next` of the question.

A question with `several` ignores the `next` of its answers. Every step must be reachable, and answers must not lead back in a circle. Let every path end in a result that says what to do.

## Tours

A tour is a list of messages, each beside a part of a page. `target` is the part's tour id. On a tool's page, each widget has the tour id `widget-` followed by its id. Leave `target` empty to show the message in the middle. Tours for everyone cannot use admin pages.

## JSON Schema

```json
{{SCHEMA}}
```
