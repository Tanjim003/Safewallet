# SafeWallet load tests (k6)

Goal: see how load moves through the JVM (Tomcat threads, Hikari pool, row locks, GC, JIT),
then compare the stack baseline with a minimal Go service.

## Two targets

| Script | Endpoint | What it measures | Compare with Go? |
|---|---|---|---|
| `ping.js` | `GET /api/bench/ping` | Stack cost only: Tomcat, filter chain, Spring MVC, Jackson. No DB, no auth | Yes, with a Go `net/http` handler returning the same JSON |
| `transfer.js` | `POST /api/wallet/send` | Real workload: JWT, 2 row locks, several queries, commit | No, this is for finding SafeWallet's bottleneck |

`/api/bench/ping` exists only with the `bench` profile.

To watch a run live in Grafana (Prometheus + Grafana, what to look at), see `MONITORING.md`.

## One-time setup

```bash
brew install k6
docker compose up -d
docker exec safewallet_postgres psql -U wallet_user -d wallet_db -c "CREATE DATABASE wallet_bench"
```

## Each session

```bash
# Terminal 1: app with bench profile (no SQL logging, no auth rate limit, GC log on)
loadtest/run-app.sh

# Terminal 2: seed once the app is up (Flyway created the tables). Re-seed before each transfer run.
loadtest/seed.sh 200

# Terminal 3: JVM metrics every 2 s while k6 runs
loadtest/scrape-metrics.sh loadtest/results/transfer-100vus-metrics.csv

# Terminal 2: the run (30 s warmup not measured, then 60 s measured)
k6 run -e VUS=100 loadtest/ping.js
k6 run -e VUS=100 -e ACCOUNTS=200 loadtest/transfer.js
```

Repeat with `VUS=500` and `VUS=1000`. Restart the app between targets so one run's JIT and heap state
does not leak into the next.

## Method

- **Warmup is excluded.** The JVM starts interpreting bytecode; the JIT compiles hot code after
  thousands of calls. Go is compiled ahead of time. Measuring warmup would compare startup, not steady state.
- **Closed model.** `constant-vus` = N users each sending the next request as soon as the last returns.
  Throughput is an output, not an input. When the server slows down, users send less
  (look up "coordinated omission").
- **Same conditions** for Java and Go: same machine, same k6 script shape, nothing else heavy running.

## Results

| Target | VUs | p50 ms | p95 ms | p99 ms | req/s | error % | Notes (Hikari pending, busy threads, GC) |
|---|---|---|---|---|---|---|---|
| ping | 100 | | | | | | |
| ping | 500 | | | | | | |
| ping | 1000 | | | | | | |
| transfer | 100 | | | | | | |
| transfer | 500 | | | | | | |
| transfer | 1000 | | | | | | |

## What to look at

- `hikari_pending > 0` for long: requests wait for one of the 10 DB connections (pool-bound).
- `tomcat_busy_threads` near 200 (default max): requests queue before reaching Spring.
- p99 spikes at the same time as entries in `results/gc.log`: GC pauses.
- Transfer errors: 409 = duplicate idempotency key, 500 with deadlock = lock ordering problem.
