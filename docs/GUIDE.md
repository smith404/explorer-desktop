# Guide

How to build, run and explain tools. To start the application, see the [README](../README.md).

- [Build a tool](#build-a-tool)
- [Who may do what](#who-may-do-what)
- [Work with results](#work-with-results)
- [See how the application is used](#see-how-the-application-is-used)
- [Change tools and content outside the application](#change-tools-and-content-outside-the-application)
- [Home page and content](#home-page-and-content)

## Build a tool

1. **Shared lists:** add the choices the tool offers, typed in or from a query.
2. **Tools > New tool:** this opens the **workbench**. For a tool you already have, choose **Workbench** in the list of tools. A released version opens locked, so first choose **Change it in a new version**. There you build the whole tool: fields, steps and output, as described below.
3. **Versions and release:** this screen shows which version is in development, in test and in production. Here you run, move and export versions. A shared list has one screen for its values and its versions.
4. **Move to test**, run it there, then **move to production**. The version must first have run successfully in test, and someone who did not change it must move it to production. Users only ever see the version in production. To change it, start a **new version** from any earlier one. **Cancel this version** gives up one that is in development or test. It stays in the list of versions, and a new version can be started from it.

### The workbench

The workbench has three views of the same tool. **Page** is what people will see, **Steps** is how input becomes output, and **Try it** is the finished page with test data. Input is blue and output is green in all of them. The lower part shows what the choices turn into, the output of each step, the limits and the checks.

1. **Add input** from the left: dropdowns, radio buttons, checkboxes, switches, button groups, sliders, number and text boxes, boxes to paste a list in, dates, ranges and notch tables. Click one, or drag it to its place. Select it to set its label, choices, limits and starting value on the right. A dropdown takes its choices from a shared list, or type them there with **Type the choices here**. Your shared lists are also there as ready-made fields.
2. **Add steps** in **Steps**: queries, storage files, scripts and documents. Drag from the dot on one block to another to connect them. While you type, the editor suggests the fields and steps you can use. A script reads the same choices as an object, `inputs`, and the lower part shows what is in it.
3. **Connect a field:** drag it to a step, or select it and open **Data** on the right. Say what it should do, such as **Keep rows that match the choices**. The workbench writes that part of the query and puts it in the right place. If it cannot be sure of the place, it uses the cursor and says so.
4. **Show the output:** select a step and choose a chart, grid or figure. Charts can be bars, lines, areas, rings, scatter, waterfalls, treemaps, heatmaps and pivot tables.
5. **Look at other choices.** The query is worked out for what is chosen now, for only what is required, and for everything filled in. A ✕ marks the ones that go wrong.
6. **Read the checks.** They find what will not work, what is probably not meant, and what would make the tool easier to use. Examples are a field that nothing uses, a query that finds nothing when a field is left empty, and input that comes after output. Many can be put right with one click.
7. **Try it.** A run saves your changes first. **Output of a step** shows what each step gave, and the query that ran. **Run again with recent results** repeats only the steps that changed, so a long query is not run again while you work on what follows it.

**Lay out the page.** **Arrange the page** puts input above output, beside it, or on another tab, and can be undone. **Sections** and **tabs** hold other items, and a section can start folded. **Outline**, on the left, lists everything on the page. On the right, **Where it is** moves the selected item to another section or tab, or gives it a set width.

| Keys | |
|---|---|
| Ctrl+S | Save |
| Ctrl+Enter | Run |
| Ctrl+Z, Ctrl+Y | Undo, redo |

**When someone else was first.** If a version was changed in another window or by another person since you opened it, saving does not overwrite it, and nothing you made is lost. You can download yours as a file that **Import/export** reads, load theirs, or replace theirs with yours. If the version has moved on to test, you can save yours as a new version. Shared lists and pages of help work in the same way.

### Set limits

Under **Rules for runs** in the workbench, say what every run is checked against: a calculation of a column of one step, for the whole result or for each value of another column, that must be at most or at least a number. **Warn from** marks values that are close. Use limits for risk appetite, such as the most exposure to one country, or to test data, such as at least one row.

The functions check the limits before a run ends. A breached limit does not stop the run. It is marked on the page, in the list of runs and in the message that the run has finished. A limit that could not be checked says why, and never counts as met. The **Limits** item shows the values that matter most on the page.

Changing a field's name also changes it in queries, scripts, file paths and PDF layouts. Word and Excel templates must be changed by hand.

The checks read queries without running them, so only a test shows whether a table or column exists.

### Let people click results

In the workbench, a chart or grid has a setting for **When a value is clicked**:

- **Filter the other results on the page.** This applies to every result that has a column of the same name. The others say that they are not filtered. Ctrl-click (Cmd-click on a Mac) adds more values, and clicking the same one again clears it. The query does not run again.
- **Fill in an input**, and run the tool again straight away if you choose that.

New charts filter the page. In a grid, choose which column can be clicked.

### How a tool turns choices into queries

What a user chooses on the page is one JSON document, the **configuration**. Every run keeps its copy. SQL and DAX steps are **templates** in the Liquid language that read it, and Groovy scripts read it as `inputs`:

```sql
SELECT {{ breakdown | column }} AS code, SUM(exposure) AS exposure
FROM holding
WHERE cob_date = {{ cob_date }}
{% if countries %} AND country IN ({{ countries }}) {% endif %}
GROUP BY {{ breakdown | column }}
```

Steps can be chained. A step can use the result of any step it is linked to, so a query's result can be changed by a script and then used in the next query:

| Step | Reads earlier results with |
|---|---|
| Groovy | `eachRow('totals') { row -> }` or `rows('totals')`, and passes rows on with `emit(code: row.code)` |
| SQL | `JOIN {{ largest }} AS l ON l.code = h.country`, or `IN ({{ largest.code }})` |
| DAX | `'Product'[Code] IN {{{ largest.code }}}`, or <code>{{{ largest }}}</code> for all its columns |

| Write | To |
|---|---|
| `{{ name }}` | Use a choice. Leave out quotes. Several choices go in `IN ({{ name }})` for SQL and `IN {{{ name }}}` for DAX |
| `{{ name \| column }}`, `{{ name \| table }}` | Let a choice decide a column or table. The input must use a shared list |
| `{% if name %} … {% elsif … %} … {% else %} … {% endif %}` | Include a part only when something is chosen. `unless` is the opposite |
| `{% if top > 5 and countries contains 'IT' %}` | Compare with `==`, `!=`, `<`, `>`, `<=`, `>=` and `contains` |
| `{% for n in notches %} … {{ n.key }} … {{ n.notch }} … {% endfor %}` | Repeat a part. `forloop.first`, `forloop.last` and `forloop.index` say where it is |
| `{% assign name = value %}`, `name.size`, `.first`, `.last`, `{{ name \| default: 0 }}` | Other helpers |
| `trades['Total Amount']` | Read a column whose name has spaces |

The path of a storage file takes the same tags, such as `limits/{{ cob_date | format: 'yyyy' }}.csv`. A value cannot add folders to it.

**Limits.** SQL can use up to 50,000 rows of an earlier result, and the source needs SQL Server 2016 or later. DAX can use up to 2,000 values in one query, so reduce the rows in a script first.

**What keeps this safe.** Values are sent separately from the query as parameters, and column names are quoted, so nothing a user enters can change what a query does. The page shows the query as you write it. Each run records the query that every step ran, which admins can see with **Show the query that ran**.

### Make Word, Excel and PDF documents

A **Document** step gives people a finished file to download. The Azure Functions make it from the results of earlier steps, and from a Word or Excel template or a PDF layout.

For **Word or Excel**:

1. Add a **Document** step and link it to the steps whose results it shows.
2. Download a **starter file** for Word or Excel. It holds a tag for every input and column. Run the tool once first, so that the columns are known.
3. Arrange and format it in Word or Excel, then upload it. The page lists every tag and says which ones the tool has nothing for.
4. **Run** it, then download the document from **Output of a step**. After a change, **Save and make it again** tries it without repeating the queries.
5. Put a **Download** item on the page. A tool without a designed page shows the button by itself. Readers can download too.

| Write in the file | To |
|---|---|
| `{{ cob_date \| format: 'd MMMM yyyy' }}`, `{{ totals.exposure \| format: '#,##0.00' }}` | Show a value the way it should look |
| `{{ holdings.exposure \| sum }}`, `{{ holdings.size }}` | Show a total, or the number of rows |
| `{% for h in holdings %}` in the first cell of a row and `{% endfor %}` in the last | Repeat a table row, with `{{ h.name }}` between them |
| `{% if countries %}` and `{% endif %}`, each in a paragraph of its own | Leave out paragraphs, tables or rows. The same works with `for` to repeat them |

In Excel, a cell with only one value keeps it as a number or date, in the cell's own format. Formulas, charts, tables, names and conditional formats that cover a repeated row grow with it. To show a value in a chart title or text box, link that to a cell.

For a **PDF**, choose **Design a PDF here** in the Document step:

1. Add headings, texts, key figures, tables, charts and page breaks, and put them in order. Texts take the same tags as Word.
2. For a table, choose its columns, their headings, formats and totals. Its headings are repeated on every page. A chart shows bars or lines, and adds up rows with the same name.
3. **Save and make it again** shows the finished PDF beside the layout, without repeating the queries.

The font has Latin, Greek and Cyrillic letters. Other characters, such as Chinese or Arabic, are shown as a question mark. A PDF cannot be made from a Word template.

**Limits.** A document can use 50,000 rows of each step. A Word document can have about 20,000 table rows, and a workbook 500,000 cells. For more, save the result itself as Excel. A template can be 5 MB.

**What keeps this safe.** Files with macros, controls, embedded files or links to other files and data are refused, as are formulas that reach outside the workbook. Data is always written as plain text, numbers and dates, and never as formulas. PivotTables and newer chart types such as waterfalls are refused too, because they would keep showing the template's figures. Each version of a tool keeps the template it was tested with. Uploads and downloads are recorded in the audit.

## Who may do what

Roles come from Entra ID. A person can have several, and may do what any of them allows.

| Role | What for |
|---|---|
| **Reader** | Help, guides and articles. Sees no tools or results |
| **Tool Reader** | Also opens tools in production and their results, but runs nothing |
| **Tool User** | Also runs tools |
| **Tool Admin** | Also builds, tests and releases tools and shared lists |
| **Content Admin** | Writes help, guides and tours. Sees no tools or results. To show tools in a tour, they also need Tool Reader |
| **Admin** | Everything |

- **Runs** opens with your own runs. **Everyone's runs** shows those of others too, and is where Tool Readers start.
- **Copy link**, on a run or on a tool that shows results, gives the address to send to someone. The link gives no extra rights: they need a role that can open results.
- **Private**, at the top of a tool, hides the results on the page and those of your next runs from everyone else. You can change it later, also on the page of the run. A scenario that runs by itself can keep its runs private too.
- An Admin can open a private run from **Activity**, and this is recorded. Nobody else can find it. People who manage the database or the storage account in Azure can still reach its data.
- A private run cannot be signed off, and a run that was signed off or sent back cannot become private. In the workbench, under **Rules for runs**, a tool can be set to have no private runs at all.
- Each tool says how long its results are kept, and whether nobody may change or delete them before then. Set both in the workbench under **Rules for runs**. After that time the results are deleted, but who ran the tool, with which choices and queries, stays. On a developer's computer, results cannot be locked, and the page of the run says so.

## Work with results

- **Save these choices**, at the top of a tool, keeps them as a **scenario** that you can open again, share with others or send as a link. It stores only what you changed, so a date that starts with the latest one is still the latest next month.
- **Run it by itself**, in a scenario, runs it on chosen days at a chosen time, until a last day within a year. It runs in the name of its owner, who is told when it finishes.
- **Notes and sign-off**, on a run's page, keep an explanation beside the numbers. Someone other than the person who ran it can sign the results off or send them back. If a limit was breached, they must say why. Notes cannot be changed or removed. The list of runs can be filtered by limits and sign-off.
- **Save as Excel** or **Save as CSV**, above any grid, saves every row that matches the search, filters and order on screen. Excel files hold up to 1,048,575 rows and have a second sheet that says which run they came from. CSV files hold up to 5 million. In CSV files, text that starts with `=`, `+`, `-` or `@` gets a `'` in front, so that a spreadsheet does not run it as a formula. Each save is recorded in the audit.
- **Compare with another run**, on a run's page, shows which choices differ and which numbers changed, largest first. Rows are matched by the columns you choose, and rows that match the same values are added up.
- **Reuse recent results**, beside the run button, skips steps whose query, values, data source and earlier results have not changed in the last 24 hours. Change one input of a tool with a 45-minute query, and only the steps that use the input run again. The page shows when the reused data was read. Leave it off to read everything again.

## See how the application is used

**Activity** shows Tool Admins how often each tool in production runs, by how many people, how often it fails or breaches a limit, and how long it takes. Admins also see who changed, released, ran, exported and signed off what, and can save that as a CSV file.

## Change tools and content outside the application

Tools and content can be moved through a JSON file, so that an AI agent or a script can write them. A Tool Admin moves tools and shared lists, a Content Admin moves content, and an Admin moves both:

1. In **Import/export**, choose what to export, or start with nothing to make something new. Download the **instructions for an AI agent** and the **JSON schema** too. The instructions hold the format, every step and widget type, the names of the data sources and shared lists, and examples.
2. Give the files to the agent and describe what you want. The agent cannot see your databases, so tell it which tables and columns to use.
3. Choose the file under **Import**. It shows what would be created or changed and every problem, with where it is. Nothing is imported until all are fixed.
4. Each import becomes a version in **development**. Move it to test and production in the usual way.

The same is available from the API: `GET` and `POST /api/packages`, `POST /api/packages/check`, `GET /api/packages/schema` and `GET /api/packages/instructions`.

## Home page and content

People start at a search box that finds tools, guides, articles, other sites and the application's own pages. Under it are their own runs that are in progress or have just finished.

### Know when a run finishes

Runs continue in the background, so people can leave the page or close the browser. They also continue after a fault or a restart of the functions, which can take about five minutes to show. **Show my last results** on a tool brings back their own newest run with its choices, or the one still in progress. While the application is open, a message appears on any page when one of their runs ends, and the toolbar shows how many finished runs they have not looked at. **Alert me when it finishes**, beside **Cancel**, also allows browser alerts for when the window is hidden.

### Write help

**Help**, in the toolbar, lists everything that is published. Content Admins create it under **Write content**:

| Kind | Use it for |
|---|---|
| How-to guide | How to do something, step by step |
| Article | Background, methods and news |
| Question and answer guide | Leading people to the right answer or tool |
| Guided tour | Showing people round a screen |
| External site | Another site that should be found by searching |

Guides and articles have a visual editor. Start from a template or paste text from Word, and add pictures by dragging or pasting them. There are also tables, coloured notes, sections that open, and links to tools and other pages. **HTML** shows the source. **Preview** shows the page as readers will see it, at full width or as on a phone, and how it looks in search results. **History** shows earlier versions and can bring one back. Changes are saved as a draft until you publish.

"Other words to find it by" helps people who search with different words from the title.

### Question and answer guides

A question and answer guide asks one question at a time. For each answer, choose the next question or the advice to end with. **Rules** can also choose what comes next from several earlier answers, for example "if region is Europe and period is a day". The editor lists questions that nobody can reach, answers that lead nowhere and guides that would go round in circles. **Preview** plays the guide. Readers can go back and change an answer.

### Guided tours

A tour is a series of messages, each beside the part of the page it is about. People can use the page while a tour is open.

1. In **Write content**, create a **Guided tour** and choose **Add stops on the screen**.
2. Click the part of a page that the first stop is about, and write what to say. **Use the page** lets you move to another page, including the page of a tool, before you pick the next part. **Message only** adds a stop that points at nothing.
3. Choose **Done**, then put the stops in order, use **Try it**, and publish.

A tour can start by itself the first time each person opens the page of its first stop. **Show me around** at the top of that page starts it at any time, and carries on where the person left it. Tours are also found by searching. A tour that visits pages for admins must be shown only to admins.

Every widget on a tool's page can be picked, and is found by the widget's id. If a part is not on the page when its stop comes up, the message is shown in the middle of the page.
