#!/usr/bin/env bash
# Resets the wallet_bench database and creates N verified users with funded wallets.
# Run after the app has started once with the bench profile (Flyway creates the tables).
# Usage: loadtest/seed.sh [accounts]      default 200
# Phones: 01900000001 .. ; password: bench-pass-123 (bench data only)
set -euo pipefail
ACCOUNTS="${1:-200}"
DB_USER="${POSTGRES_USER:-wallet_user}"

docker exec -i safewallet_postgres \
  psql -v ON_ERROR_STOP=1 -q -U "$DB_USER" -d wallet_bench -v accounts="$ACCOUNTS" <<'SQL'
CREATE EXTENSION IF NOT EXISTS pgcrypto;
TRUNCATE transactions, daily_transfer_totals, wallets, users RESTART IDENTITY CASCADE;

-- One BCrypt hash ($2a$, cost 10, same as BCryptPasswordEncoder) reused for every user
WITH pw AS (SELECT crypt('bench-pass-123', gen_salt('bf', 10)) AS hash)
INSERT INTO users (phone, full_name, password, is_verified, role)
SELECT '019' || lpad(i::text, 8, '0'), 'Bench User ' || i, pw.hash, true, 'USER'
FROM generate_series(1, :accounts) AS i, pw;

INSERT INTO wallets (user_id, balance, is_frozen)
SELECT id, 1000000.00, false FROM users;

SELECT count(*) AS seeded_users FROM users;
SQL
