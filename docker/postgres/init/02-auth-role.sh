#!/bin/sh
# Creates the auth-service DB role and schema. Runs only on first init (empty volume).
set -eu

auth_role="${VHG_AUTH_DB_USER:?VHG_AUTH_DB_USER must be set}"
auth_password="${VHG_AUTH_DB_PASSWORD:?VHG_AUTH_DB_PASSWORD must be set}"
auth_owner="${VHG_AUTH_DB_OWNER:?VHG_AUTH_DB_OWNER must be set}"
auth_owner_password="${VHG_AUTH_DB_OWNER_PASSWORD:?VHG_AUTH_DB_OWNER_PASSWORD must be set}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  -v auth_role="$auth_role" -v auth_password="$auth_password" \
  -v auth_owner="$auth_owner" -v auth_owner_password="$auth_owner_password" <<'SQL'
CREATE ROLE :"auth_owner" LOGIN PASSWORD :'auth_owner_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
CREATE ROLE :"auth_role" LOGIN PASSWORD :'auth_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
CREATE SCHEMA IF NOT EXISTS auth AUTHORIZATION :"auth_owner";
GRANT USAGE ON SCHEMA auth TO :"auth_role";
ALTER DEFAULT PRIVILEGES FOR ROLE :"auth_owner" IN SCHEMA auth GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"auth_role";
ALTER DEFAULT PRIVILEGES FOR ROLE :"auth_owner" IN SCHEMA auth GRANT USAGE, SELECT ON SEQUENCES TO :"auth_role";
SQL

echo "Bootstrap complete: auth roles '$auth_owner'/'$auth_role' created."
