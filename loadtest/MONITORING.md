# Watching a load test in Grafana

How to see a k6 run live, and what to look at. Read `README.md` first for the test method.

## How the pieces connect

```
k6 ──HTTP load──▶ SafeWallet :8080 ──/actuator/prometheus──┐  (Prometheus pulls every 5 s)
 │                                                         ▼
 └──── k6 results (remote write, pushed) ───────────▶ Prometheus :9090 ◀── Grafana :3000 (queries, draws)
```

- **Micrometer** (in the app) counts requests, threads, pool connections, heap and GC.
  **Actuator** prints the current values as text at `/actuator/prometheus`.
- **Prometheus** is a time-series database. It *pulls* that page every 5 s and stores each value
  with a timestamp. The app does not know Prometheus exists; if it stops, transfers keep working.
- **Grafana** stores nothing. It sends PromQL queries to Prometheus and draws the answers.
- **k6** *pushes* its own numbers (latency as the client saw it) into Prometheus, so both views
  are on one dashboard.

## Run it

```bash
# Once per session: Postgres, Redis, Prometheus, Grafana
docker compose --profile monitoring up -d
```

Open <http://localhost:3000> → Dashboards → SafeWallet → **SafeWallet load test**.
Set the time range to "Last 15 minutes"; it refreshes every 5 s.

For each run (200, then 500 VUs):

```bash
# Terminal 1: fresh app (Ctrl+C the previous one first)
loadtest/run-app.sh
```

```bash
# Terminal 2: once the app is up
loadtest/seed.sh 200
```

```bash
# Terminal 2: the run, with k6 results sent to Prometheus
K6_PROMETHEUS_RW_SERVER_URL=http://localhost:9090/api/v1/write \
K6_PROMETHEUS_RW_TREND_STATS='p(50),p(95),p(99),max' \
k6 run -o experimental-prometheus-rw -e VUS=200 -e ACCOUNTS=200 loadtest/transfer.js
```

`scrape-metrics.sh` still works if you also want a CSV; Grafana does not need it.

k6 prints a warning that `experimental-prometheus-rw` is deprecated and planned for removal in
k6 v3 (OpenTelemetry replaces it). It works on k6 v2.

After the test, stop everything:

```bash
docker compose --profile monitoring stop
```

`stop` keeps data; `docker compose down -v` deletes the Postgres volume, so avoid `-v`.
Prometheus has no volume: its history is lost when the container is removed, not when stopped.

## What to look at: RED and USE

Two checklists cover almost every performance question.

### RED, for the service: how do users experience it?

| Signal | Panel | Healthy | Worry when |
|---|---|---|---|
| **Rate** | Request rate by endpoint | flat during the measured minute | drops while VUs stay the same: the server is slowing down |
| **Errors** | Errors: 5xx ratio | 0 | anything above 0; read the app log |
| **Duration** | Transfer latency p50/p95/p99 | p99 close to p95 | p99 far above p95 (a few requests wait much longer: queueing, locks, GC) |

Why **p99 and not the average**: 1,000 requests at 10 ms and 10 at 2 s average 30 ms, which
looks fine, yet 1% of users waited 2 s. Percentiles show the tail; averages hide it.

Why we needed **histograms** (`percentiles-histogram` in `application-bench.yml`): the app exports
how many requests fell into each latency bucket (`le` = "less or equal"). Prometheus adds the
buckets up and estimates the percentile with `histogram_quantile`. You cannot average p99s from
different moments or instances; you can add buckets.

### USE, for each resource: why is it slow?

Utilization = how busy. **Saturation = how much work is waiting.** Errors = failures.
A resource at 100% with no queue is fine; a growing queue is the bottleneck.

| Resource | Utilization panel | Saturation signal |
|---|---|---|
| Tomcat threads (max 200) | Tomcat threads: busy vs max | busy stuck at max: requests queue before Spring sees them |
| Hikari DB pool (max 10) | Hikari: active vs max | **pending > 0** and rising connection wait time |
| CPU | CPU usage | system near 100%: k6, Postgres and the JVM fight over the laptop |
| Heap and GC | JVM heap, GC pauses | long pauses at the same time as p99 spikes |

### Reading the panels together

- **p99 rises, Hikari pending rises, CPU is low**: pool-bound. Requests wait for a DB connection,
  not for CPU. Tuning candidates: pool size, shorter transactions, fewer queries per request.
- **Whole request p99 far above sendMoney p99**: time is lost before the service method runs:
  waiting for a pool connection, or the JWT filter's user lookup (`JwtAuthFilter` queries the DB
  on every request).
- **p99 spikes line up with GC pauses**: memory pressure; check `loadtest/results/gc.log`.
- **k6 p99 far above server p99**: requests wait before Tomcat even times them (accept queue),
  or k6 itself is short of CPU.
- **Request rate falls while VUs stay flat**: in a closed model each VU waits for its answer,
  so a slower server receives fewer requests. Throughput is an output, not an input.

## Logs worth reading during a run

| Where | Look for | Means |
|---|---|---|
| Terminal 1 (app, WARN and above) | `Connection is not available, request timed out` | Hikari pool empty for 30 s: pool-bound |
| Terminal 1 | `deadlock` | lock ordering broken (should not happen) |
| `loadtest/results/gc.log` | `Pause` lines with long times | GC pauses; compare times with p99 spikes |
| `docker logs safewallet_postgres` | `deadlock detected`, `canceling statement` | database-side lock problems |
| k6 output | `login failed` in setup | seed missing, or app on the wrong database |

## PromQL used by the dashboard

```promql
# Requests per second, per endpoint, over the last 30 s
sum by (uri) (rate(http_server_requests_seconds_count{uri!~"/actuator.*"}[30s]))

# p99 latency of transfers, from histogram buckets
histogram_quantile(0.99, sum by (le) (rate(http_server_requests_seconds_bucket{uri="/api/wallet/send"}[30s])))

# Share of 5xx; "or vector(0)" turns "no 5xx series at all" into 0 instead of "No data"
(sum(rate(http_server_requests_seconds_count{status=~"5.."}[30s])) or vector(0))
  / sum(rate(http_server_requests_seconds_count[30s]))

# Requests waiting for a DB connection
sum(hikaricp_connections_pending)
```

- `rate(x[30s])`: per-second increase of a counter over 30 s. Counters only go up; `rate` turns
  them into "per second". Use it on `_count`, `_sum` and `_bucket`, never on gauges.
- Gauges (`hikaricp_connections_pending`, `tomcat_threads_busy_threads`) are read as they are.
- Try queries yourself: Grafana → Explore, or <http://localhost:9090>.

## Limits of these numbers

Everything runs on one laptop: k6, the JVM, Postgres and Docker share the same CPUs. Use the
numbers to compare before and after a change on this machine, not as a production capacity.
In a company, load tests run in a separate performance environment sized like production, and
the same Prometheus/Grafana dashboards watch production all the time, with alerts on p99 and
error rate (look up SLOs).
