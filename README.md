# Explorer Desktop

A web application in which admins build multi-step analysis tools without writing a front end, and everyone else runs them, explores the results and shares them.

A tool asks for choices, such as dates, countries or a slider, and turns them into SQL and DAX queries, Groovy scripts and finished Word, Excel or PDF documents. Queries may run for an hour. People can close the browser and are told when a run ends.

![A tool: choices at the top, key figures and charts below](docs/pictures/tool.png)

## How a tool is built

The **workbench** shows one tool in three ways: the page that people see, the steps that turn choices into results, and the finished page to try out. Everything is drawn or dragged, and the code is always in sight.

![The steps of a tool, and below them the choices as JSON, the query and what is sent to the data source](docs/pictures/workbench-steps.png)

The left box below the picture is what people chose, as JSON. The middle is the query that reads it, as a [Liquid](https://shopify.github.io/liquid/) template. The right is what the data source gets. The workbench tries every query with nothing, something and everything chosen, and marks what goes wrong.

![The page of a tool in the workbench, with fields to add on the left](docs/pictures/workbench-page.png)

## What is in it

- **Steps that build on each other:** SQL Server, Azure Analysis Services, files in storage accounts, Groovy scripts and documents. Steps that do not depend on each other run at the same time.
- **Versions** that move from development to test to production. Someone who did not change a version has to release it.
- **Results to work with:** filter by clicking a chart, compare two runs, save as Excel, sign off, and check every run against limits.
- **Scenarios** that are saved, shared and run on a schedule.
- **Help that is written in the application:** articles, guided tours, and guides in which the next question depends on the last answer.
- **Import and export** as JSON with a schema and instructions, so that an AI agent can write a tool. People test and release it.
- **Six roles**, private runs, an audit trail, and results that can be locked against change.

The [guide](docs/GUIDE.md) explains all of it.

## How it works

```mermaid
flowchart LR
  browser["Angular"] --> api["Server<br/>Spring Boot"]
  api --> db[("SQL Server<br/>tools, runs, content")]
  api -- "run" --> queue[["Storage queue"]]
  queue --> functions["Durable Functions<br/>Java"]
  functions --> db
  functions -- "reads only" --> sources[("Data sources<br/>SQL Server, files")]
  functions --> scripts["Script service<br/>Groovy, no network"]
  functions <--> dax["DAX function<br/>.NET"]
  dax -- "reads only" --> cubes[("Analysis<br/>Services")]
  functions --> results[("Results<br/>Parquet in storage")]
  dax --> results
  api -- "pages, charts, files" --> results
```

- **The server never touches a data source.** It knows their names, and reads stored results with DuckDB. Only the functions have access, and they refuse an account that is able to write.
- **What people choose cannot change what a query does.** Values are sent as parameters, and only names from a list can become columns.
- **Scripts run in a service of their own,** without a network or access to data, in a new process each time.
- **Runs survive faults.** The functions retry, continue after a restart, and end runs that nobody is working on.
- **In Azure, each part has its own identity** with only the rights it needs. Only Analysis Services needs a certificate, because it does not accept managed identities.

The [plan](docs/PLAN.md) has the design and the reasons for it.

## Status

This is a personal project. It works completely on one computer, and every change has to pass the tests and checks below.

**It has never run on Azure or against a real Analysis Services server.** Locally, DAX steps return recorded results. The Azure files compile and the scripts for the database rights are tested, but the sign-in with Entra ID, the identities and the alerts are not proven there. The [backlog](docs/BACKLOG.md) says what is still open.

## Run locally

Docker and Bash are needed. The build tools run in containers.

```
./local/start.sh          # build and start, then open http://localhost:8080
docker compose down       # stop; add --volumes to erase the data
```

The first start adds three example tools with made-up holdings. **Largest exposures** shows how steps are chained: a query grouped by the user's choice, a script that ranks the result, and a query that uses the ranking. **Rating stress** is larger. It notches ratings by country and industry for a chosen business date. **Exposure report** makes a Word, an Excel and a PDF document. Start a new version of any of them to see how it is made. It also adds a guide, an article, a question guide and a link to search for. `python3` is needed for these examples and the end-to-end check.

Choose one or more roles at the top right. This sign-in exists only in the `local` profile, which refuses to start in Azure.

DAX steps return recorded results: a data source whose model is `Exposure` returns `local/recordings/Exposure.csv`, whatever the query. Add files there to record more models.

| Folder | Contents |
|---|---|
| `web` | Angular front end |
| `api` | Spring Boot server, which also serves the front end |
| `functions` | Java Azure Functions that run tools step by step |
| `dax-function` | .NET Azure Function that queries Azure Analysis Services |
| `script-runner` | Isolated service that runs Groovy |
| `engine`, `dataset`, `documents` | Shared code: tool definitions, step types, Parquet results, Word, Excel and PDF files |
| `infra` | Azure resources (Bicep) |
| `local` | Local setup, build wrappers and the checks of the whole application |

## Test

```
./local/mvn.sh -T1C package                       # Java, against real SQL Server and storage containers
./local/npm.sh test && ./local/npm.sh run lint    # Angular
./local/dotnet.sh test                            # .NET
./local/e2e.py                                    # whole application; start it first
./local/browser.sh                                # whole application in a browser; start it first
./local/sonar.sh                                  # SonarQube, on a server that is started for this; after the first two
./local/scan.sh code && ./local/scan.sh images    # known vulnerabilities, secrets and unsafe settings
```

On GitHub, `.github/workflows/build.yml` runs all of them for every change, and needs no accounts or settings. Any failed test, Sonar issue, known vulnerability or secret stops it. Exceptions are in `.trivyignore.yaml`, `.gitleaks.toml` and `sonar-project.properties`, each with its reason. Every image and action has an exact version, and Dependabot suggests newer ones.

`./local/browser.sh pictures` takes the pictures on this page again.

## Deploy

[docs/DEPLOY.md](docs/DEPLOY.md) has the steps for Azure and the settings of data sources.

## Licence

Copyright (c) 2026 K2-Software GmbH. Released under the [MIT License](LICENSE). Every source file starts with a line that says so; add it to new files too.

Libraries and the bundled Noto Sans fonts keep their own licences. [THIRD-PARTY.md](THIRD-PARTY.md) lists them all. The fonts use the [SIL Open Font License](documents/src/main/resources/com/explorerdesktop/documents/NotoSans-LICENSE.txt).
