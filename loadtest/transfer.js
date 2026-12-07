// Real workload: JWT check, 2 pessimistic row locks, several queries and a commit per request.
// Seed first with the same account count: loadtest/seed.sh 200
// Usage (repo root): k6 run -e VUS=100 -e ACCOUNTS=200 loadtest/transfer.js
// Fewer ACCOUNTS = more lock contention on the same wallets.
import http from 'k6/http';
import { check } from 'k6';
import { measureThresholds, scenarios, summarize } from './summary.js';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const VUS = Number(__ENV.VUS || 100);
const ACCOUNTS = Number(__ENV.ACCOUNTS || 200);
const WARMUP = __ENV.WARMUP || '30s';
const DURATION = __ENV.DURATION || '60s';
const PASSWORD = 'bench-pass-123';
const JSON_HEADERS = { 'Content-Type': 'application/json' };

export const options = {
  scenarios: scenarios(VUS, WARMUP, DURATION),
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
  thresholds: measureThresholds,
  setupTimeout: '180s',
};

function phone(i) {
  return '019' + String(i).padStart(8, '0');
}

// Log in every seeded account once; not part of the measured numbers
export function setup() {
  const tokens = [];
  const BATCH = 20;
  for (let start = 1; start <= ACCOUNTS; start += BATCH) {
    const reqs = [];
    for (let i = start; i < Math.min(start + BATCH, ACCOUNTS + 1); i++) {
      reqs.push(['POST', `${BASE}/api/auth/login`,
        JSON.stringify({ phone: phone(i), password: PASSWORD }), { headers: JSON_HEADERS }]);
    }
    for (const res of http.batch(reqs)) {
      if (res.status !== 200) {
        throw new Error(`login failed (${res.status}): ${res.body}. Did seed.sh run with ACCOUNTS=${ACCOUNTS}?`);
      }
      tokens.push(res.json('data.token'));
    }
  }
  return { tokens };
}

export default function (data) {
  const sender = Math.floor(Math.random() * ACCOUNTS);
  let receiver = Math.floor(Math.random() * (ACCOUNTS - 1));
  if (receiver >= sender) receiver += 1; // any account except the sender

  const res = http.post(`${BASE}/api/wallet/send`, JSON.stringify({
    recipientPhone: phone(receiver + 1),
    amount: 1.00,
    // Unique per request: without it the server derives a key per minute and returns 409 on repeats
    idempotencyKey: `k6-${__VU}-${__ITER}-${Date.now()}`,
  }), { headers: { ...JSON_HEADERS, Authorization: `Bearer ${data.tokens[sender]}` } });

  check(res, { 'status 200': (r) => r.status === 200 });
}

export function handleSummary(data) {
  return summarize(data, 'transfer', VUS, DURATION);
}
