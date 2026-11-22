#!/bin/sh
# First-start bootstrap for the local PostgreSQL container (ADR-0001).
#
# Creates the vector extension, the application role, and the privilege boundary that makes
# row-level security meaningful: an owner runs migrations, a separate non-owner role serves traffic.
# Without that split, the owner would bypass RLS and every policy would be decorative.
#
# Runs as the superuser created by POSTGRES_USER, only when the data volume is empty.

set -eu

app_role="${VHG_APP_ROLE:?VHG_APP_ROLE must be set}"
app_password="${VHG_APP_PASSWORD:?VHG_APP_PASSWORD must be set}"

psql -v ON_ERROR_STOP=1 \
     --username "$POSTGRES_USER" \
     --dbname "$POSTGRES_DB" \
     -v app_role="$app_role" \
     -v app_password="$app_password" \
     -v db_name="$POSTGRES_DB" <<'SQL'
-- pgvector must be installed by a superuser; the app role never has this right.
CREATE EXTENSION IF NOT EXISTS vector;

-- Application role: login only, no elevated attributes, and crucially NOBYPASSRLS.
CREATE ROLE :"app_role" LOGIN PASSWORD :'app_password'
    NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;

-- The app role may use the schema but not create objects in it, so it cannot add a table
-- without RLS or swap one for a policy-free copy.
GRANT CONNECT ON DATABASE :"db_name" TO :"app_role";
GRANT USAGE ON SCHEMA public TO :"app_role";
REVOKE CREATE ON SCHEMA public FROM PUBLIC;

-- Tables created later by the owner (Flyway migrations) must be usable by the app role
-- without a manual grant per migration. RLS policies still decide which rows it sees.
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"app_role";
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO :"app_role";
SQL

echo "Bootstrap complete: role '$app_role' created (no BYPASSRLS, no table ownership)."
