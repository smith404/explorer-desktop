-- Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
-- Run after the job that creates the tables has finished for the first time, and again after a release whose notes ask for it.
-- Replace "explorer" with the value of the Bicep "name" parameter.

-- The server reads and writes data, but does not change tables.
ALTER ROLE db_datareader ADD MEMBER [explorer-api];
ALTER ROLE db_datawriter ADD MEMBER [explorer-api];
-- It can only add to the record of who did what, and to notes and sign-offs.
DENY UPDATE, DELETE ON dbo.audit_event TO [explorer-api];
DENY UPDATE, DELETE ON dbo.run_note TO [explorer-api];
DENY INSERT, UPDATE, DELETE ON dbo.flyway_schema_history TO [explorer-api];

GRANT SELECT, INSERT, UPDATE, DELETE ON dbo.data_source TO [explorer-functions];
GRANT SELECT ON dbo.item TO [explorer-functions];
GRANT SELECT ON dbo.item_version TO [explorer-functions]; -- shared lists
GRANT SELECT, UPDATE ON dbo.run TO [explorer-functions];
GRANT SELECT, UPDATE ON dbo.run_step TO [explorer-functions];

-- Lets tools and shared lists use this database as a data source, limited to one schema. Leave out if not wanted.
GRANT SELECT ON SCHEMA::reference TO [explorer-sources];
