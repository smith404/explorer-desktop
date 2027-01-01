-- Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
-- Run once after the first deployment, as a member of the database administrators group, and before the job that creates the tables.
-- Replace "explorer" with the value of the Bicep "name" parameter.
CREATE USER [explorer-schema] FROM EXTERNAL PROVIDER;
ALTER ROLE db_ddladmin ADD MEMBER [explorer-schema];
ALTER ROLE db_datareader ADD MEMBER [explorer-schema];
ALTER ROLE db_datawriter ADD MEMBER [explorer-schema];
CREATE USER [explorer-api] FROM EXTERNAL PROVIDER;
CREATE USER [explorer-functions] FROM EXTERNAL PROVIDER;
CREATE USER [explorer-sources] FROM EXTERNAL PROVIDER;
