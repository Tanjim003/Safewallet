// Baseline: cost of the stack itself (Tomcat, filter chain, Spring MVC, Jackson). No DB, no auth.
// This is the like-for-like target for the Go comparison.
// Usage (repo root): k6 run -e VUS=100 loadtest/ping.js
import http from 'k6/http';
import { check } from 'k6';
import { measureThresholds, scenarios, summarize } from './summary.js';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const VUS = Number(__ENV.VUS || 100);
const WARMUP = __ENV.WARMUP || '30s';
const DURATION = __ENV.DURATION || '60s';

export const options = {
  scenarios: scenarios(VUS, WARMUP, DURATION),
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
  thresholds: measureThresholds,
};

export default function () {
  const res = http.get(`${BASE}/api/bench/ping`);
  check(res, { 'status 200': (r) => r.status === 200 });
}

export function handleSummary(data) {
  return summarize(data, 'ping', VUS, DURATION);
}
