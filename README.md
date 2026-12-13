# SafeWallet

[![CI/CD](https://github.com/Tanjim003/Safewallet/actions/workflows/ci.yml/badge.svg)](https://github.com/Tanjim003/Safewallet/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot 4.1](https://img.shields.io/badge/Spring%20Boot-4.1-6DB33F)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-15-4169E1)

**A digital wallet backend that moves money safely when many requests arrive at once.**
Designed and built from scratch with Java, Spring Boot and PostgreSQL.

[Live API docs (Swagger)](https://safewallet-vmmy.onrender.com/swagger-ui/index.html) | [Load-test guide](loadtest/README.md) | [Monitoring guide](loadtest/MONITORING.md)

## Highlights

- **1,200+ transfers per second** at 200 concurrent users, p99 under 280 ms, 0% errors ([local k6 test](#load-test))
- **No deadlocks between opposite transfers:** wallet rows are always locked in the same order
- **No double charges on retry:** idempotency keys, backed by a unique database constraint
- **Secured API:** stateless JWT, role-based access, and per-IP rate limiting on the auth endpoints
- **32 automated tests** run in GitHub Actions against real PostgreSQL and Redis before every deploy

## Architecture

```mermaid
flowchart LR
    C[Client] --> RL[Rate limit filter<br/>auth endpoints]
    RL --> JWT[JWT filter<br/>Spring Security]
    JWT --> CT[Controllers]
    CT --> S[Services]
    S --> F[Fraud checks]
    S --> P[PaymentProvider<br/>fake implementation]
    S --> PG[(PostgreSQL<br/>users, wallets, transactions)]
    S --> R[(Redis<br/>OTP only)]
    S -. metrics .-> M[Prometheus + Grafana]
```

It is a monolith on purpose: a transfer changes two wallets, a transaction record and a daily total, and one database transaction keeps them consistent.

## How a transfer works

Everything below runs in one database transaction. If any step fails, nothing is saved.

1. Lock both wallet rows (`SELECT ... FOR UPDATE`), lower user ID first
2. Reject if a wallet is frozen or the balance is too low
3. Reject if the sender would pass the daily limit (30,000)
4. Reject if the idempotency key was already used
5. Move the money, flag suspicious transfers for review, save the transaction and update the daily total

## Problems solved

| Problem | Solution | Trade-off |
|---|---|---|
| A→B and B→A transfers at the same time could each hold one lock and wait for the other | Always lock the lower user ID first, whatever the direction | Transfers on the same wallet wait in line |
| A client retry could send the money twice | Idempotency key with a `UNIQUE` constraint; a repeat returns `409` | The client gets an error, not the original response |
| A Redis failure during sign-up rolled back the new user | Commit the user and wallet first, then call Redis | The account can exist before its OTP is sent |
| A valid token for a deleted user was still treated as a normal user | The JWT filter loads the user on each request and returns `401` if missing | One extra query per request |
| Summing all of today's transfers on every request gets slower as history grows | Keep a running total per wallet per day | One more row to update per transfer |
| A Redis outage could make the platform restart a healthy app | Redis is left out of the liveness and readiness checks | A Redis outage needs its own alert |

## Load test

k6 with 200 concurrent users calling `POST /api/wallet/send`. Each run had a 30 s warm-up (not counted) and 60 s of measurement.

| Run | p50 | p95 | p99 | Throughput | Errors |
|---|---|---|---|---|---|
| 1 | 165 ms | 228 ms | 277 ms | 1,233 req/s | 0% |
| 2 | 118 ms | 175 ms | 220 ms | 1,679 req/s | 0% |

**Bottleneck: the database connection pool.** All 10 connections were busy while about 189 requests waited for one. The transfer logic itself took 15 ms or less (p99) and JVM CPU stayed near 10%, so most of the response time was waiting.

The app, database and k6 all ran on one laptop (Apple M4, 16 GB), so these numbers show how the app behaves under load, not what the hosted version can handle. The next step is to change only the pool size and measure again.

## Tech stack

| Area | Tools |
|---|---|
| Backend | Java 21, Spring Boot 4.1, Spring Security, Spring Data JPA |
| Data | PostgreSQL, Flyway migrations, Redis (OTP) |
| Testing | JUnit 5, Mockito, k6 |
| Operations | Docker, GitHub Actions, Render, Micrometer, Prometheus, Grafana |

## API

| Method | Endpoint | Access | Purpose |
|---|---|---|---|
| POST | `/api/auth/register` | Public | Create a user and wallet |
| POST | `/api/auth/verify-otp` | Public | Verify the phone number |
| POST | `/api/auth/login` | Public | Get a JWT |
| GET | `/api/wallet/balance` | User | Current balance |
| POST | `/api/wallet/send` | User | Transfer money |
| POST | `/api/wallet/withDraw` | User | Withdraw money |
| GET | `/api/transactions?page=0&size=20` | User | Transaction history |
| POST | `/api/admin/wallet/topUp?targetPhone=...` | Admin | Add money to a wallet |

Example transfer:

```bash
curl -X POST http://localhost:8080/api/wallet/send \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"recipientPhone":"01822222222","amount":250.00,"note":"Lunch","idempotencyKey":"demo-001"}'
```

```json
{
  "success": true,
  "message": "Transfer Successful",
  "data": {
    "transactionId": 2,
    "recipientPhone": "01822222222",
    "amount": 250.00,
    "balanceAfter": 750.00,
    "status": "SUCCESS",
    "createdAt": "2026-12-13T13:12:48.696572"
  }
}
```

| Status | When |
|---|---|
| `400` | Invalid input or not enough balance |
| `401` / `403` | Not logged in / not allowed |
| `409` | Idempotency key already used |
| `422` | Daily transfer limit exceeded |
| `429` | Too many auth requests from one IP |

## Run it locally

You need Java 21 and Docker.

```bash
git clone https://github.com/Tanjim003/Safewallet.git
cd Safewallet
cp .env.example .env        # then set JWT_SECRET, e.g. from: openssl rand -base64 64 | tr -d '\n'
docker compose up -d        # PostgreSQL and Redis

set -a; source .env; set +a # load .env into this shell
./mvnw spring-boot:run
```

Open http://localhost:8080/swagger-ui/index.html. There is no SMS provider yet, so the OTP is printed in the application log.

New users have the `USER` role. To try the top-up endpoint, make one an admin:

```bash
docker exec safewallet_postgres psql -U wallet_user -d wallet_db \
  -c "UPDATE users SET role='ADMIN' WHERE phone='01711111111'"
```

## Tests and CI/CD

`./mvnw test` needs PostgreSQL and Redis running; [ci.yml](.github/workflows/ci.yml) shows the exact setup. The tests cover lock order, transfers, sign-up when Redis is down, JWT and role checks, rate limiting and health checks.

Every pull request runs the tests. A push to `main` runs them again and deploys to Render only if they pass.

## Project status

**Working today:** sign-up with OTP, login, transfers, transaction history, fraud checks, admin top-up, withdrawals, CI/CD, metrics and load tests.

**Known limitations**

- Withdrawals and top-ups do not lock the wallet row yet, so one that overlaps another withdrawal or a transfer can leave a wrong balance or pay out too much. Transfers do lock both wallets. This is the next fix.
- On the live site Redis is currently unavailable, so new accounts cannot be verified there. The API docs work, and the full flow works locally.
- Payments use a fake provider and OTPs go to the log. No real money or SMS is involved.
- Some expected errors, such as a wrong password, return `500` instead of a `4xx` status.
- Rate limits are kept in memory, so each app instance counts separately.

**Next:** lock withdrawals and top-ups, correct the remaining error codes, tune the connection pool and re-test, then move to a double-entry ledger.

## Author

**Tanjim Hossain** | [GitHub](https://github.com/Tanjim003) | [LinkedIn](https://www.linkedin.com/in/tanjim-hossain-9882821b1)
