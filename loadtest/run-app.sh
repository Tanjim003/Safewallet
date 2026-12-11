#!/usr/bin/env bash
# Starts SafeWallet for load testing: bench profile, fixed heap, GC log.
# Run it yourself from the repo root: loadtest/run-app.sh
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p loadtest/results

# spring-dotenv does not load .env with Boot 4 here, so export it into this shell
set -a; . ./.env; set +a

./mvnw -q -DskipTests package

# .env exports SPRING_DATASOURCE_URL (dev DB), and env vars beat application-bench.yml.
# Command-line args beat env vars, so pass the bench DB here to be sure.
BENCH_DB=jdbc:postgresql://localhost:5433/wallet_bench

# Fixed heap (-Xms = -Xmx) so heap resizing does not add noise between runs.
# GC log shows every pause; compare it with p99 latency spikes.
exec java -Xms512m -Xmx512m \
  -Xlog:gc*:file=loadtest/results/gc.log:time,uptime,level,tags \
  -jar target/safewallet-0.0.1-SNAPSHOT.jar --spring.profiles.active=bench \
  --spring.datasource.url="$BENCH_DB" \
  --spring.flyway.url="$BENCH_DB"
