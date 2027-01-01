# Deploy and run on Azure

- [Deploy](#deploy)
- [Data sources](#data-sources)

## Deploy

None of this has been tried on Azure yet. The Bicep files compile, and the database scripts are tested against a local SQL Server.

### Set up once for each environment

1. **Register the application in Entra ID.** Add two single-page redirect URIs: the site address, and the same address followed by `/signed-in/index.html`, which is where signing in again ends. Expose the scope the front end asks for (see `web/src/app/core/session.ts`), and add the app roles `Admin`, `ToolAdmin`, `ContentAdmin`, `ToolUser`, `ToolReader` and `Reader`. Assign people or groups to the roles. Keep the `oid` claim in the access token, because it decides which runs belong to whom.
2. **Create a service principal** with read access to the Analysis Services models.
3. **Create** a resource group, a container registry, and a runner for GitHub Actions in a network that reaches the one of the application. The runner needs Docker, `az`, `gh`, `jq` and `unzip`. It is needed because the function apps, the databases and the storage accounts have no public access. Let only the deployment use it: in a public repository, anyone can propose a change that runs code.
4. **Let GitHub sign in to Azure** with a federated credential, so that no password is stored. The identity needs Contributor and Role Based Access Control Administrator on the resource group, and AcrPush on the registry.
5. **In GitHub, create the environments** `test` and `production`, and require an approval for `production`. Set for the repository or for each environment:

| Name | Kind | Value |
|---|---|---|
| `DEPLOY_RUNNER` | Variable of the repository | Label of the runner |
| `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID` | Variable | The identity of step 4 |
| `RESOURCE_GROUP`, `REGISTRY` | Variable | Names |
| `DEPLOY_PARAMETERS` | Secret | A Bicep parameter file for `infra/main.bicep` as JSON, without the images and the registry |

6. **Run the workflow "Deploy"** with **Very first deployment** ticked. It creates everything but the server.
7. **Give the parts their rights in the database,** as a member of its administrators group: run `infra/database-users.sql`, start the job `<name>-schema`, which creates the tables, and then run `infra/database-access.sql`.
8. **Upload the certificate** of the service principal, with its private key, as `analysis-services` to the vault in the output `daxVault`. Passwords for data sources go to the one in `functionsVault`. Allow the address in `outboundIpAddress` through the Analysis Services firewall. Analysis Services cannot join a private network, so this is the one connection that goes over a public address.
9. **Grant the `sources` identity read access** to each SQL Server database and storage container that tools use.

### Deploy a version

Run the workflow **Deploy**. It takes what the build of the same commit has tested, brings it to test, and after approval to production. In each, it first brings the database up to date. If that fails, it stops, and the version that is running stays. Without GitHub, `infra/package.sh` and `infra/deploy.sh` do the same.

### Who can do what in Azure

Each part has an identity of its own, with only the rights it needs:

| Part | Can | Cannot |
|---|---|---|
| Server | Read results, write document templates, ask for and cancel runs, use the application's tables | Change results or tables, or change what the audit, the notes and the sign-offs say |
| Java functions | Write, lock and delete results, and record runs | See the audit, or change tools |
| DAX function | Write results | Reach the database, or the code and passwords of the other functions |
| Data sources (`sources`) | Read what tools may read | Reach the application's own data, except the schema `reference` |
| Schema job | Change tables | Anything else |

### Logs and messages

Everything goes to one Log Analytics workspace: the server, the functions, sign-ins to the database, changed results and use of the vaults. The address in the parameter `alertEmail` gets a message when a run was stuck, a message in a queue failed too often, errors pile up, someone fails to sign in to the database several times, or the server keeps restarting.

### Settings

`RELEASE_SECOND_PERSON` in `infra/compute.bicep` decides whether someone who changed a version may move it to production. It is `true`, so they may not. The local application sets it to `false`, so that one person can try everything.

The `resultLock` Bicep parameter says how results are protected when their tool wants that nobody can change them. Use `Locked` for production. Nobody can undo such a lock, not even Microsoft, and the storage account cannot be deleted before the last lock ends. Use `Unlocked` to try the application out.

The site is reachable only from the virtual network. Connect your own network to it, or put a gateway in front.

## Data sources

Data sources are configured in the Java function app and nowhere else. The functions publish each one's name, type and description to the application database every few minutes. That is all the server and its admins can see: never an address, user name or secret.

The `dataSources` Bicep parameter becomes the `DATA_SOURCES` setting, a JSON list:

```json
[{"name": "sales", "environments": ["SANDBOX"], "type": "SQLSERVER", "description": "Trades and holdings",
  "server": "test.database.windows.net", "database": "sales"},
 {"name": "sales", "environments": ["LIVE"], "type": "SQLSERVER", "description": "Trades and holdings",
  "server": "prod.database.windows.net", "database": "sales"}]
```

| Field | Meaning |
|---|---|
| `environments` | `SANDBOX` for development and test, `LIVE` for production, or both. A tool in production never uses a source that is only for test, or the reverse |
| `type` | `SQLSERVER`, `ANALYSIS_SERVICES` or `STORAGE` |
| `server` | Server name, `asazure://` address, or storage account address |
| `database` | Database, model or storage container |
| `maxQueries` | How many queries may run on it at once: 4 unless set, and at most 100. Other steps wait for their turn. Test and production count separately |
| `username`, `secret` | Only for a source that cannot use the managed identity. `secret` is the name of a setting that holds the password. Add it with the `dataSourceSecrets` parameter |

- **Accounts must be read-only, and this is checked.** Before a SQL step runs, the functions ask the server what the account may do in every database it can open. If it may change data or structure, run a procedure or act as another user, the step fails and names the permission. A passed check is reused for 10 minutes. `db_datareader`, or `SELECT` on chosen schemas, is enough. SQL steps also run in a transaction that is never committed.
- One person can have five queries running at once. The setting `QUERIES_PER_PERSON` of the Java functions changes that.
- Cancelling a run also stops its queries at the data source, within a few seconds.
- DAX steps must start with `EVALUATE` or `DEFINE`, because Analysis Services accepts commands through the same connection. The application cannot check the service principal's role, so give it read access only.
- Prefer the managed identity: leave out `username` and `secret`. If a source needs a password, keep it in Key Vault. The functions read it through a Key Vault reference.
- Azure SQL lets people read while others write. If the application's own database is on another SQL Server, turn on `READ_COMMITTED_SNAPSHOT` for it. `local/setup.sql` does this for local use.
- The application's own SQL Server can also be a data source, for example for shared lists. Put the tables in its `reference` schema. The `sources` identity can read that schema only, so tools cannot reach runs or other people's inputs.
- `docker-compose.yml` has the local ones.
