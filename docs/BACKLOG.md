# Backlog

In priority order. Value is judged by how many people it helps and how often. Effort is relative: **S** is one screen or endpoint, **M** touches several parts, **L** changes how tools are defined or run.

The Java server and the web application can read the application database and stored results, but never a tool's data sources. Anything that needs new data must be a run in the functions. The **Where** column shows this: *Results* works from stored results alone, *Functions* needs a run or a change there.

## Before launch: findings of the code review

From the review of 1 January 2027. Line numbers may have moved a little since then. Nothing has been deployed, so nothing old needs to be supported: stored data, the tool format and the API may all change.

### Simplify while nothing is live

| # | Finding | What to do | Effort | Code |
|---|---|---|---|---|
| R23 | **Two editors for steps.** Lists have their own, without completion or checks, so everything is fixed twice | Use the workbench for lists. Delete the other editor, its preview and the endpoint (about 300 lines) | M to L | [step-settings.ts](../web/src/app/flow/step-settings.ts), [query-preview.ts](../web/src/app/flow/query-preview.ts), [definition-editor.ts](../web/src/app/pages/definition-editor.ts), [RunController.java:338](../api/src/main/java/com/explorerdesktop/api/runs/RunController.java#L338) |
| R24 | **Quick fixes in the workbench depend on the wording of Java messages.** Changing a sentence removes the fix, and no test notices | Send problems as data: code, step, input, item, line and text | M | [advice.ts:83-100](../web/src/app/designer/advice.ts#L83), [DefinitionValidator.java](../engine/src/main/java/com/explorerdesktop/engine/model/DefinitionValidator.java) |
| R26 | **Each SQL query is built three times,** and its tables are turned into JSON six times | Build it once and pass it on. Shorten tables in the stored copy | S to M | [StepQuery.java](../engine/src/main/java/com/explorerdesktop/engine/query/StepQuery.java), [QueryParameters.java:76-85](../engine/src/main/java/com/explorerdesktop/engine/query/QueryParameters.java#L76) |
| R27 | **The web application has its own copy of 599 lines of server types,** and adds the time zone by hand in 18 places | Send times with their zone, and generate the types from the server or test that they match | M | [models.ts](../web/src/app/core/models.ts) |

### Smaller fixes

| # | Finding | What to do | Effort | Code |
|---|---|---|---|---|
| R33 | **Wasted work:** each status request reads the whole tool definition, lists of runs carry all inputs, files are downloaded while the database is locked, and every key typed redraws all charts | Load only what is shown | M | [RunController.java:189-198](../api/src/main/java/com/explorerdesktop/api/runs/RunController.java#L189), [design-state.ts:34-42](../web/src/app/designer/design-state.ts#L34) |

## Before the first real users

| # | Item | Why | Effort | Where |
|---|---|---|---|---|
| 1 | **Deploy to Azure and prove it:** Entra sign-in and signing in again, the rights of every identity, a real Analysis Services server, a 60-minute query, stopping one, the deployment workflow, and the alerts. Also Java 25 on the chosen Functions plan, a DNS name for the site, temporary disk space for large steps, more than 20 scripts within five minutes, and locking, extending and deleting results, which the local storage emulator cannot do | Nothing here has run on Azure yet, so this is the largest risk | L | All |
| 2 | **Remove unused pictures and document templates, and protect the record of a run.** Results are deleted or locked as each tool says (built). The run itself, with its choices, queries, limits and sign-off, is in the database, where a database administrator could still change it | For evidence, what produced a result matters as much as the result. Writing that record beside the locked results would protect it in the same way | S to M | Functions |
| 3 | **Areas that protect tools,** such as Pricing, assigned in Entra | Everyone with a tool role sees every tool in production. Some groups will have data that not everyone may see. All reads already go through one check. **Each installation decides who** | M | Server |
| 4 | **Stop scheduled runs of people who lost their role or left** | They go on until the last day of the schedule, at most a year. The server only learns someone's roles when they sign in | S | Server |
| 5 | **Email or Teams messages** when a scheduled run finishes, fails or breaches a limit | Messages only appear in the application today. **Each installation chooses the channel** | S | Server |

## Next

| # | Item | Why | Effort | Where |
|---|---|---|---|---|
| 6 | **Limits that come from data,** such as a table of limits per country, counterparty or portfolio | Limits are fixed numbers in the tool today. Large sets of limits are kept elsewhere and change often | M | Functions |
| 7 | **Run several scenarios together** and see them side by side | Stress tests compare a base case with many others. Two runs can be compared today | M | Functions |
| 8 | **One measure over time,** by business date | Shows whether an exposure is creeping towards its limit | M | Results |
| 9 | **Catalogue of tables and columns,** published by the functions as they do for data sources | An AI agent or admin must know the names today. This gives completion in the query editor and lets imports be checked | M | Functions |
| 10 | **Drill-down** from a chart or pivot table to the rows behind it | The usual next step after a first look | M | Results |
| 11 | **Filter, join and aggregate steps without code** | Admins can build more without Groovy, and there is less script to review | M | Functions |
| 12 | **Several scenarios or runs in one document,** such as a monthly risk pack | Saves copying figures into a report by hand | M | Functions |
| 13 | **Favourites and recent tools** on the home page | Fewer searches | S | Server |
| 14 | **A second person approves content** before it is published | Tools need this already, pages do not | S | Server |

## Later

| # | Item | Why | Effort | Where |
|---|---|---|---|---|
| 15 | **Direct access for AI agents** (an MCP server) to read the format, check, import and test drafts in the sandbox | Replaces passing files by hand. Promotion stays with a person | M | Server |
| 16 | **Dashboards** with results from several tools | One page for a morning review | L | Results |
| 17 | **Show or hide parts of a page** by what is chosen | Simpler pages for complicated tools | M | Web |
| 18 | **Help where it is needed:** "?" beside inputs, "Was this helpful?", review reminders, a glossary, video | Keeps help used and correct | M | Server |
| 19 | **Repeat a step for each value, and use one tool in another** | Large scenario sets without copying steps | L | Functions |
| 20 | **Read files that people upload** as an input | Portfolios and overrides that are not in a database. Needs a virus scan and limits | M | Functions |
| 21 | **More in documents:** a logo, ring and stacked charts in PDFs, tags for screen readers, and the tool's own charts in Word | Word, Excel and PDF documents are built, with bar and line charts in PDFs | M | Functions |
| 22 | **Find older runs** by tool, person and date | The Runs page only has the latest 200, and its search looks only at those | S | Server |

## Done from this list

From the review (R1 to R22, R25, R28 to R32 and R34 to R40): text is only stored as HTML, and Markdown is refused with an explanation. Saving in the workbench, in shared lists and in pages of help loses nothing, also when someone else was first. The search box leaves alone what is typed, lists and calendars work with the keyboard, and a script's result is described by the files that arrived and not by what the script says. The server does not start without the Entra client id, reports faults of its own as such, and records an export before it sends it. Lint finds forgotten waits, and the compiler checks list positions. The schema version stays in the tool format, because exported files live longer than an installation. There are tests with real sign-in tokens, with several people at once, with faults in the middle of a run, and for the messages between Java and .NET. Numbers and empty text are stored without losing anything, number fields keep what is typed, workbench settings reach the right item, sorted results show every row once, scheduled runs wait out short faults and old lists, a version that was only in test cannot skip the second person, and Liquid is the only way to use a value in queries and file paths. People are recorded by their Entra id, the database schema is one file, and the OpenAPI description of tools is gone. Numbers and requests have a largest size, accounts that can write through a linked server, a server right, msdb or a single column are refused, and only Tool Admins see the technical reason why a step failed. Each tool says how long its results are kept and whether anyone may change them. Each part of the application has only the rights it needs in Azure, and the audit can only be added to. Runs recover from faults, or end with an explanation. DAX queries can have any length, data sources are protected from too many queries, and cancelling stops a query at its source. Memory and disk have limits, logs and alerts are connected, a page keeps its state when the network fails or the sign-in expires, and GitHub builds, tests, scans and deploys everything.

Earlier: roles for reading results, own runs first, links to share and private runs, limits and checks on data, saved scenarios with links, scheduled runs, notes and sign-off, a second person to release tools, the activity screen, pivot tables and heatmaps, the workbench, Word, Excel and PDF documents, a release path from development to test to production, import and export for tools and content, question guides, the visual editor, reuse of unchanged steps, saving results as Excel or CSV, comparing two runs, pages in one style with tabs, and the roles Admin, Tool Admin, Content Admin, Tool User and Reader.
