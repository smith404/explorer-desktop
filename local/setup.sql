-- Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
-- Application database, plus separate sample sources for sandbox and live.
IF DB_ID('explorer') IS NULL CREATE DATABASE explorer;
-- Reading never waits for writing, as in Azure SQL.
IF EXISTS (SELECT 1 FROM sys.databases WHERE name = 'explorer' AND is_read_committed_snapshot_on = 0)
    ALTER DATABASE explorer SET READ_COMMITTED_SNAPSHOT ON WITH ROLLBACK IMMEDIATE;
IF DB_ID('sales_sandbox') IS NULL CREATE DATABASE sales_sandbox;
IF DB_ID('sales_live') IS NULL CREATE DATABASE sales_live;
IF SUSER_ID('tool_reader') IS NULL CREATE LOGIN tool_reader WITH PASSWORD = '$(READER_PASSWORD)';
GO
USE sales_sandbox;
IF OBJECT_ID('trade') IS NULL
BEGIN
    CREATE TABLE trade (id INT PRIMARY KEY, region VARCHAR(10), amount DECIMAL(18, 2), traded DATE);
    INSERT INTO trade SELECT TOP (300000) n, CHOOSE(n % 3 + 1, 'North', 'South', 'East'), n % 1000 / 10.0, DATEADD(DAY, n % 365, '2026-01-01')
    FROM (SELECT ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) n FROM sys.all_columns a CROSS JOIN sys.all_columns b) x;
END
IF OBJECT_ID('holding') IS NULL
BEGIN
    -- Made-up holdings for the "Rating stress" example.
    CREATE TABLE country (code CHAR(2) PRIMARY KEY, name NVARCHAR(40), region VARCHAR(20));
    INSERT INTO country VALUES ('GB', 'United Kingdom', 'Europe'), ('FR', 'France', 'Europe'), ('DE', 'Germany', 'Europe'), ('IT', 'Italy', 'Europe'),
        ('ES', 'Spain', 'Europe'), ('US', 'United States', 'Americas'), ('CA', 'Canada', 'Americas'), ('BR', 'Brazil', 'Americas'),
        ('JP', 'Japan', 'Asia Pacific'), ('AU', 'Australia', 'Asia Pacific'), ('SG', 'Singapore', 'Asia Pacific'), ('IN', 'India', 'Asia Pacific');
    CREATE TABLE industry (code VARCHAR(10) PRIMARY KEY, name NVARCHAR(40));
    INSERT INTO industry VALUES ('BANK', 'Banking'), ('ENERGY', 'Energy'), ('PROPERTY', 'Real estate'), ('RETAIL', 'Retail'), ('TECH', 'Technology'), ('TRANSPORT', 'Transport');
    CREATE TABLE rating (position INT PRIMARY KEY, code VARCHAR(4), default_rate FLOAT);
    INSERT INTO rating VALUES (1, 'AAA', 0.0001), (2, 'AA+', 0.0002), (3, 'AA', 0.0003), (4, 'AA-', 0.0004), (5, 'A+', 0.0006), (6, 'A', 0.0009),
        (7, 'A-', 0.0013), (8, 'BBB+', 0.0020), (9, 'BBB', 0.0032), (10, 'BBB-', 0.0055), (11, 'BB+', 0.0095), (12, 'BB', 0.0160), (13, 'BB-', 0.0270),
        (14, 'B+', 0.0450), (15, 'B', 0.0750), (16, 'B-', 0.1200), (17, 'CCC', 0.2600);
    CREATE TABLE holding (id INT PRIMARY KEY, cob_date DATE, country CHAR(2), industry VARCHAR(10), rating VARCHAR(4), exposure DECIMAL(18, 2));
    WITH days AS (SELECT day, ROW_NUMBER() OVER (ORDER BY day) d FROM (SELECT DATEADD(DAY, value, CAST('2026-12-01' AS DATE)) day FROM GENERATE_SERIES(0, 29)) x
            WHERE DATEDIFF(DAY, '19000101', day) % 7 < 5),
        numbers AS (SELECT value n FROM GENERATE_SERIES(1, 600))
    INSERT INTO holding SELECT ROW_NUMBER() OVER (ORDER BY d, n), day, c.code, i.code, r.code, (1000 + (n * 7919 + d * 31) % 9000) * 100
    FROM days CROSS JOIN numbers
    JOIN (SELECT code, ROW_NUMBER() OVER (ORDER BY code) p FROM country) c ON c.p = n % 12 + 1
    JOIN (SELECT code, ROW_NUMBER() OVER (ORDER BY code) p FROM industry) i ON i.p = (n / 12) % 6 + 1
    JOIN rating r ON r.position = (n * 13 + n / 7) % 13 + 2;
END
IF USER_ID('tool_reader') IS NULL CREATE USER tool_reader FOR LOGIN tool_reader;
ALTER ROLE db_datareader ADD MEMBER tool_reader;
GO
USE sales_live;
IF OBJECT_ID('trade') IS NULL
BEGIN
    CREATE TABLE trade (id INT PRIMARY KEY, region VARCHAR(10), amount DECIMAL(18, 2), traded DATE);
    INSERT INTO trade VALUES (1, 'North', 1200, '2026-01-31'), (2, 'South', 950, '2026-01-31'), (3, 'East', 10, '2026-01-31');
END
IF OBJECT_ID('holding') IS NULL
BEGIN
    -- Made-up holdings for the "Rating stress" example.
    CREATE TABLE country (code CHAR(2) PRIMARY KEY, name NVARCHAR(40), region VARCHAR(20));
    INSERT INTO country VALUES ('GB', 'United Kingdom', 'Europe'), ('FR', 'France', 'Europe'), ('DE', 'Germany', 'Europe'), ('IT', 'Italy', 'Europe'),
        ('ES', 'Spain', 'Europe'), ('US', 'United States', 'Americas'), ('CA', 'Canada', 'Americas'), ('BR', 'Brazil', 'Americas'),
        ('JP', 'Japan', 'Asia Pacific'), ('AU', 'Australia', 'Asia Pacific'), ('SG', 'Singapore', 'Asia Pacific'), ('IN', 'India', 'Asia Pacific');
    CREATE TABLE industry (code VARCHAR(10) PRIMARY KEY, name NVARCHAR(40));
    INSERT INTO industry VALUES ('BANK', 'Banking'), ('ENERGY', 'Energy'), ('PROPERTY', 'Real estate'), ('RETAIL', 'Retail'), ('TECH', 'Technology'), ('TRANSPORT', 'Transport');
    CREATE TABLE rating (position INT PRIMARY KEY, code VARCHAR(4), default_rate FLOAT);
    INSERT INTO rating VALUES (1, 'AAA', 0.0001), (2, 'AA+', 0.0002), (3, 'AA', 0.0003), (4, 'AA-', 0.0004), (5, 'A+', 0.0006), (6, 'A', 0.0009),
        (7, 'A-', 0.0013), (8, 'BBB+', 0.0020), (9, 'BBB', 0.0032), (10, 'BBB-', 0.0055), (11, 'BB+', 0.0095), (12, 'BB', 0.0160), (13, 'BB-', 0.0270),
        (14, 'B+', 0.0450), (15, 'B', 0.0750), (16, 'B-', 0.1200), (17, 'CCC', 0.2600);
    CREATE TABLE holding (id INT PRIMARY KEY, cob_date DATE, country CHAR(2), industry VARCHAR(10), rating VARCHAR(4), exposure DECIMAL(18, 2));
    WITH days AS (SELECT day, ROW_NUMBER() OVER (ORDER BY day) d FROM (SELECT DATEADD(DAY, value, CAST('2026-12-01' AS DATE)) day FROM GENERATE_SERIES(0, 29)) x
            WHERE DATEDIFF(DAY, '19000101', day) % 7 < 5),
        numbers AS (SELECT value n FROM GENERATE_SERIES(1, 600))
    INSERT INTO holding SELECT ROW_NUMBER() OVER (ORDER BY d, n), day, c.code, i.code, r.code, (1000 + (n * 7919 + d * 31) % 9000) * 250
    FROM days CROSS JOIN numbers
    JOIN (SELECT code, ROW_NUMBER() OVER (ORDER BY code) p FROM country) c ON c.p = n % 12 + 1
    JOIN (SELECT code, ROW_NUMBER() OVER (ORDER BY code) p FROM industry) i ON i.p = (n / 12) % 6 + 1
    JOIN rating r ON r.position = (n * 13 + n / 7) % 13 + 2;
END
IF USER_ID('tool_reader') IS NULL CREATE USER tool_reader FOR LOGIN tool_reader;
ALTER ROLE db_datareader ADD MEMBER tool_reader;
GO
USE explorer;
-- Reference data for lists. Tools can read this schema and nothing else in the application database.
IF SCHEMA_ID('reference') IS NULL EXEC('CREATE SCHEMA reference');
GO
IF OBJECT_ID('reference.rating_scale') IS NULL
    SELECT position, code INTO reference.rating_scale FROM sales_sandbox.dbo.rating;
IF USER_ID('tool_reader') IS NULL CREATE USER tool_reader FOR LOGIN tool_reader;
GRANT SELECT ON SCHEMA::reference TO tool_reader;
GO
