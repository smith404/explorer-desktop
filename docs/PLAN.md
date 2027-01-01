# Explorer Desktop: application plan

Status: phases 1 to 4 are built except where marked, and run locally. What comes next is in [BACKLOG.md](BACKLOG.md). It has not been deployed to Azure. Items marked **Assumed** have not been confirmed.

## 1. Purpose

A web application in which Tool Admins graphically build multi-step analysis tools, and Tool Users run and explore them.

## 2. Decisions

| Topic | Decision |
|---|---|
| Front end | Angular |
| Server | Java, Spring Boot |
| Long-running work | Azure Functions, results persisted to a storage account |
| DAX | Azure Analysis Services, through a .NET Function |
| Other data sources | SQL Server / Azure SQL, and files in storage accounts. No other databases |
| Scripts | Groovy, written by Tool Admins only |
| Query length | DAX queries can be very large and run for 30–60 minutes |
| Releasing tools | A version moves from development to test to production |
| Roles | Admin does everything. Tool Admin builds and runs tools. Content Admin writes help and sees no runs. Tool User runs tools. Tool Reader only sees results. Reader only sees help. A person can have several |
| Visibility | People start with their own runs. Everyone who may see results can open the runs of others, unless the owner made them private |
| Local testing | SQL Server in Docker |
| Content | Help pages, guided tours and related features are part of the application |

## 3. Roles

Entra ID app roles, checked by the server on every request.

| Action | Reader | Tool Reader | Tool User | Content Admin | Tool Admin | Admin |
|---|---|---|---|---|---|---|
| Tours and help | Yes | Yes | Yes | Yes | Yes | Yes |
| Open live tools and runs that are not private; explore, compare and export their results | No | Yes | Yes | No | Yes | Yes |
| Run live tools | No | No | Yes | No | Yes | Yes |
| Make an own run private, or visible again | No | No | Yes | No | Yes | Yes |
| Open someone else's private run, which is recorded | No | No | No | No | No | Yes |
| Cancel a run | No | No | Own (**Assumed**) | No | All that are not private | All |
| Save, share and schedule scenarios | No | No | Own | No | All | All |
| Write notes on runs; sign off a run that someone else made | No | No | Yes | No | Yes | Yes |
| See how tools are used | No | No | No | No | Yes | Yes |
| See who did what | No | No | No | No | No | Yes |
| See runs and results of versions in development and test (**Assumed**) | No | No | No | No | Yes | Yes |
| Build, test and promote tools and shared lists, including Groovy steps | No | No | No | No | Yes | Yes |
| See queries and the names of data sources | No | No | No | No | Yes | Yes |
| Write and publish help pages, question guides, links and tours | No | No | No | Yes | No | Yes |
| Import and export | No | No | No | Content | Tools and shared lists | Both |

A person can hold several roles and may do what any of them allows. For example, Content Admin with Tool User writes help and runs tools. Nothing a Reader, Tool Reader or Content Admin opens reads a data source: a shared list that is due to be loaded again stays as it is until someone who may run tools needs it. Visibility is decided in one server-side policy class, and every request about a run goes through it. A run belongs to the fixed Entra identifier of a person (`oid`), because a sign-in name can change or be given to someone else.

Later, a tool could belong to an **area**, such as Pricing, which is also assigned in Entra. Opening it would then need the area as well as a role. Roles say what someone may do, and areas with what, so that groups do not need roles of their own.

Consequence: data sources are queried with service identities. Anything a live tool returns is visible to everyone who may see results, unless the run is private, and per-user row-level security is not applied.

## 4. What a tool is

One versioned JSON document, checked against a schema, with three parts.

- **Inputs:** typed variables with defaults and validation.
- **Flow:** a directed graph of steps.
  - Sources: SQL, DAX, storage file (CSV, Parquet, JSON), earlier result
  - Transforms: filter, join, union, aggregate, pivot, calculated column, Groovy
  - Control: branch, for-each, call another tool
  - Outputs: dataset, CSV/Excel export
  - **Configuration:** what the user chose, as JSON. SQL and DAX steps are Liquid templates that read it and the results of linked steps. Liquid was chosen over Velocity because people who write queries find it easy to read, and because Velocity templates can call Java code, which has allowed attacks on the server. The application has its own small reader for it, so that values become query parameters instead of text.
- **Page:** widgets on a 12-column grid (inputs, run button, chart, grid, headline figure, text, panels, tabs) bound to inputs and step results. A tool without a designed page gets a standard one.

Only drafts can be changed.

**Limits (built).** A tool can hold limits that every run is checked against. The functions judge them, because they already hold the results, and store the outcome with the run. Limits are fixed numbers in the version of the tool, so changing one goes through test and release like any other change.

**Scenarios (built).** Named choices for a tool, kept or shared, which can run by themselves on a schedule. The server starts them, and only one server can take each one that is due.

**Reuse (built).** A run can ask to use stored results from the last 24 hours. A step qualifies if its query, values, data source and earlier results are the same as before. The time its data was read is shown, and stays the same however often it is reused. This is off unless the user asks, because the data may have changed.

**Import and export (built).** Tools and content can be written to a JSON file, changed outside the application, for example by an AI agent, and imported again. An import is checked by the same rules as the editors, creates drafts only, and changes nothing if any part has a problem.

The document uses the application's own format, because OpenAPI has no way to describe layout, charts or steps.

### Shared lists

Choices such as countries, business dates or the rating scale are shared lists that any tool can use.

- A list is typed in, or comes from SQL, DAX, storage or Groovy steps. Each value can have a label and a group. Choosing groups in one input narrows another, for example regions and countries.
- Lists use the same versions and stages as tools, and are stored in the same tables. A tool in test reads the lists in test.
- A list from a query is loaded when it goes live and again when it is used after its set number of hours. Nothing is loaded on a timer. Until a new load finishes, the previous values are offered.
- The server checks every chosen value against the list before a run starts.
- The order of a list can carry meaning. A notch moves a rating by one place in the rating scale.

### Development, test and production

Each version moves through these stages. A tool has at most one version in each of the first three.

| Stage | Who can run it | Data it reads |
|---|---|---|
| Development (`DRAFT`), can be changed | Tool Admins | Test data sources (`SANDBOX`) |
| Test (`SANDBOX`), fixed | Tool Admins | Test data sources (`SANDBOX`) |
| Production (`LIVE`), fixed | Everyone | Production data sources (`LIVE`) |
| Replaced (`RETIRED`) | Nobody | None |
| Cancelled (`CANCELLED`), before production | Nobody | None |

- A data source has one name and can point to different places for test and production. A tool never falls back from one to the other, so a test cannot read production data by accident.
- Users and readers only ever get the version in production. The server refuses them every other version, and its queries.
- A new version can start as a copy of any earlier one.
- A version in development or test can be cancelled, which makes room for another. Moving a newer version into test cancels the one that is there. A cancelled version is kept with its test runs, and cannot be run or go to production.
- A version can move to production only after that exact definition has run successfully in test.
- Whoever changed a version cannot move it to production themselves. This is a setting, and is on unless it is turned off. Restoring an earlier version is not held up by it.
- Moving a version to production replaces the one before it. A replaced version can be restored, which rolls back. Only versions that were in production can be replaced, so nothing reaches production this way without a second person.
- Every run keeps a copy of the definition it used, and every promotion is recorded.

## 5. Architecture

```
Browser (Angular)
   |  HTTPS, Entra ID token
Spring Boot API ---- Azure SQL (application tables)
   |      |  \------ DuckDB: page/filter/join over Parquet results
   |      \--------- short previews (strict time and row limits)
   | start run
Java Functions (Durable orchestration)
   |-- SQL and storage steps
   |-- Word, Excel and PDF documents
   |-- transforms (DuckDB)
   |-- DAX steps ----> queue --> .NET Function --> Azure Analysis Services
   \-- Groovy steps -> isolated script container
   |
Storage account: Parquet results, documents, document templates, logs
```

- Data sources are configured only in the Java Functions. They publish names, types and descriptions to the application database, which is all the API knows. [DEPLOY.md](DEPLOY.md) describes the setting.
- The Functions read data sources with a separate identity from the one that records runs, so a tool's query cannot use the application's own access.
- The application's SQL Server can also be a data source, limited to its `reference` schema, for example to fill shared lists.
- The API serves the Angular build, so no cross-origin setup is needed.
- Results are streamed to storage, never held fully in memory.
- The DAX Function reports completion through a queue, avoiding HTTP timeouts. Short previews call it directly.
- Azure can stop a running Function during scale-in (60 minutes' grace) or platform updates (10 minutes' grace). Each attempt writes to its own folder and counts only once its manifest is written, so steps can be retried safely.
- A DAX step is tried up to three times, and a run waits up to four hours for it. A 30–60 minute query can still be cut short by a platform update and start again. If that happens often, the .NET Function should move to a Container Apps job, or the query should be split.
- Each data source takes a limited number of queries at once, four unless it says otherwise, and each person can have five. A step takes its place in the database when it starts. Steps without a place wait outside the functions, so they cost nothing, and ask again for up to 12 hours.
- Cancelling goes through a queue of its own. The functions leave a mark in storage that every running query looks for every three seconds, and the query is then stopped at SQL Server or Analysis Services.
- Recording what happened is tried again for about half an hour, so a short fault of the database does not lose a run. Every five minutes a timer looks for runs that nobody is working on, and ends them with an explanation. Messages that fail too often are put aside and raise an alert.
- The request for a DAX query is stored beside the results, and the queue only carries its path, because a message in a queue holds about 48 KB.
- The server reads at most two pages of results and makes two files at a time. Others wait up to 30 seconds and are then asked to try again. Results it has downloaded take at most 4 GB, and the oldest go first.
- While a run is followed in the browser, faults of the network only slow down the asking. When a sign-in expires, requests wait until the person has signed in again in a small window, so nothing on the page is lost.
- A result is a folder of Parquet files of limited size, plus a manifest. A document is a result with one file and no columns.
- Documents are made in the Functions by the `documents` module, from the results of earlier steps and a Word or Excel template or a PDF layout. The layout is part of the tool's definition, so it needs no storage of its own. PDFs are drawn with Apache PDFBox, which has the Apache 2.0 licence, and the font Noto Sans, which has the SIL Open Font License. The API stores the templates, checks that a tool has what they ask for, and passes on finished documents. Its identity can write only to the container of templates. A template is stored under the hash of its content and never changes, so every version of a tool and every old run keeps its own.

### Azure Analysis Services constraints

- It does not support managed identities. The DAX Function uses a service principal, with a certificate in Key Vault and read-only model access.
- It cannot join a virtual network. Access is limited by its IP firewall, so the DAX Function needs a fixed outbound IP. This exception to private networking needs security sign-off.
- There is no local or Docker version. See section 8.

### Groovy isolation

Scripts run in a short-lived container with no secrets, no network, and CPU, memory and time limits. This still applies when only admins write scripts: Groovy's own restrictions are not a security boundary, and a mistake must not expose credentials or take down the server.

## 6. Content management

- **Home page (built):** a search box and nothing else, except the user's own runs that are in progress or finished since they last looked. A run counts as seen once its owner opens the result.
- **Search (built):** tools, guides, articles, links to other sites and system pages. The server returns only what the user's role can open. Every word must match; names count most, then keywords, descriptions and text.
- **Guides, articles and links (built):** written by Content Admins in a visual editor with templates, pictures, tables, notes and sections that open, or as HTML. There is a preview for wide and narrow screens and a history of versions. Scripts and unsafe HTML are removed when shown. The published version stays in place while a draft is edited.
- **Question guides (built):** each answer decides the next question or the advice, and a question can depend on several earlier answers. Loops and steps that cannot be reached are reported.
- **Help page (built):** everything that is published, for everyone.
- **Still to come for guides:** video, and links that open a tool with its fields filled in.
- **Guided tours:** built by clicking real screen elements; start on first visit or on demand; progress remembered; work inside built tools. Screen elements carry stable tour ids from the first phase.
- **Help in context:** "?" on screens, step types and widgets.
- **Also:** starter templates, glossary, "What's new", favourites and recent items, "Was this helpful?", review reminders.
- **Notification when a run finishes (built):** a message on any page, a count in the toolbar, and browser alerts if allowed. Only while the application is open; email or Teams would be an addition.
- No channels, entity editor or data migration (**Assumed**).

## 7. Database

Eleven tables. People are recorded by their id from Entra ID, which never changes. Names are kept beside it only for reading. Shared lists are items, so they need none of their own. Pictures are kept here and not in the storage account, so that a page and its pictures are backed up together:

| Table | Holds |
|---|---|
| `item` | Tools, shared lists, guides, articles, question guides, links, tours: name, kind and description |
| `item_version` | Versioned JSON document, stage, author, promotion, search text |
| `version_editor` | Who changed a version, so that someone else releases it |
| `data_source` | Names, types and descriptions of the data sources, published by the functions |
| `run` | Tool version, requester, scenario, inputs, status, timings, and how it did against the limits, and until when its results are kept |
| `run_step` | Step status, row count, result location, error, the query that ran, and what a later run needs to reuse it |
| `run_note` | Notes, sign-offs and rejections. Never changed or removed |
| `scenario` | Named choices for a tool, who can use them, and when they run by themselves |
| `content_image` | Pictures used in content |
| `user_item_state` | Tour progress (built); favourites, recent use and feedback (to come) |
| `audit_event` | Who changed or accessed what |

Per-item sharing is omitted while everyone sees everything. Flyway creates the schema and adds its own history table. Until the first deployment the schema is one file, `V1__schema.sql`, and a change to it means making local databases again. After that, each change gets a file of its own.

## 8. Local development and testing

| Production | Local |
|---|---|
| Azure SQL with managed identity | SQL Server in Docker with a local login; same driver and scripts |
| Storage account | Azurite in Docker |
| Isolated script service | The same script image in Docker with networking disabled |
| Entra ID | Development-only sign-in with a role switch; cannot start in production |
| Azure Analysis Services | Recorded results from CSV files; no server is available for testing |

Real DAX can only be proven against a real Azure Analysis Services server.

## 9. Security and quality

- Values in SQL and DAX are bound parameters, never pasted into query text. Column names chosen by a user must come from a shared list, and are quoted.
- Each run keeps its definition, its configuration, and the query that every step ran. Only admins can see queries.
- Imported files and scripts from outside get no special trust: they become drafts, and a person tests and promotes them.
- Each tool says how long its results are kept. The functions delete them after that, once no later run uses them, and keep the run itself. A tool can lock the results of runs in production: when a run ends, each of its files gets a time-based lock in the storage account, which nobody can shorten or remove. Protected runs never use files of other runs, because Azure allows few changes to a lock.
- Saving a result as a file is recorded in the audit. Text in a CSV file that a spreadsheet would run as a formula is marked as text.
- Read-only source accounts. The functions refuse a SQL Server account that can do more than read on the server, in any database or through a linked server, never commit, and send only DAX queries to Analysis Services. Tools can use only the servers, databases and containers configured in the Functions.
- Rules and calculated columns use a small expression language, never executed JavaScript.
- Builds fail on: a failed Sonar quality gate or any new issue; vulnerable dependencies or images; leaked secrets.
- Each build produces a software bill of materials.
- In Azure each part has its own identity, with rights for single containers, queues and vaults. The function apps keep their code and secrets in accounts of their own, so none can replace the code of another. The server cannot change tables, and can only add to the audit, the notes and the sign-offs. A job with another identity changes the tables. Tests use the same scripts as Azure.
- Every log goes to one workspace, and faults send a message.

## 10. Phases

1. **End-to-end core:** sign-in and roles; one SQL, DAX, storage and Groovy step each; stored results in a paged grid; development, test and production stages; local Docker setup; build checks; Azure infrastructure code.
2. **Page designer**
   - Stage 1 (built): designer with drag, resize, undo and preview; inputs, notch tables, business dates and shared lists; charts, grids and headline figures.
   - Stage 2 (built): click a chart or grid value to filter the page or fill in an input.
   - Workbench (built): the page, the data that choices make and the query side by side; ready-made ways to connect a field to a query; each query worked out for three sets of choices; checks with fixes; the page can be tried in place.
   - Later: rules for showing and hiding widgets.
   - Built: waterfalls, treemaps, heatmaps and pivot tables; page arrangements, sections and tabs; the steps in the workbench.
3. **Flow designer**
   - Built: a picture of the steps that arranges itself; drag from one step to another to link them; undo; test, with each step's status and result in place.
   - Later: ready-made filter, join and aggregate steps that need no code; previews of one step without running the rest.
4. **Content:** home page, search, guides, articles, links guided tours, question guides, pictures, import and export (built); help in context (to come).
5. **Exploration:** result reuse, saving as Excel or CSV, comparing two runs, scenarios and scheduled runs (built); drill-down, loops, nested tools.
6. **Governance:** limits, notes and sign-off, a second person for releases, audit and usage screens, and how long results are kept (built).

## 11. Assumptions to confirm

- Java 25, Angular 22, a current Spring Boot 4 release, .NET 10, Groovy and DuckDB (includes native code) are permitted.
- Container Apps and Flex Consumption Functions; Bicep; GitHub.
- Each tool says how long its results are kept, and whether they are locked. Results of tests are kept for at most 90 days, and those of shared lists for 30, except the newest.
- Results return up to tens of millions of rows. **Not yet confirmed; affects sizing.**
