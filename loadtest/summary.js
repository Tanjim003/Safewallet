// Prints the numbers we record for each run and saves the full k6 summary as JSON.
// Only the "measure" scenario counts: warmup (JIT not yet compiled) is excluded.

function durationSeconds(d) {
  const m = /^(\d+)(s|m)$/.exec(d);
  if (!m) throw new Error(`DURATION must look like 60s or 2m, got ${d}`);
  return Number(m[1]) * (m[2] === 'm' ? 60 : 1);
}

// Thresholds on the measure scenario make k6 keep these sub-metrics in the summary
export const measureThresholds = {
  'http_req_duration{scenario:measure}': ['max>=0'],
  'http_req_failed{scenario:measure}': ['rate>=0'],
  'http_reqs{scenario:measure}': ['count>=0'],
};

export function scenarios(vus, warmup, duration) {
  return {
    warmup: { executor: 'constant-vus', vus, duration: warmup, gracefulStop: '0s' },
    measure: { executor: 'constant-vus', vus, duration, startTime: warmup },
  };
}

export function summarize(data, name, vus, duration) {
  const d = data.metrics['http_req_duration{scenario:measure}'].values;
  const failRate = data.metrics['http_req_failed{scenario:measure}'].values.rate;
  const count = data.metrics['http_reqs{scenario:measure}'].values.count;
  const rps = count / durationSeconds(duration);

  const text = [
    '',
    `${name} | ${vus} VUs | measured ${duration}, warmup excluded`,
    `  p50 ${d.med.toFixed(1)} ms | p95 ${d['p(95)'].toFixed(1)} ms | p99 ${d['p(99)'].toFixed(1)} ms | max ${d.max.toFixed(1)} ms`,
    `  throughput ${rps.toFixed(0)} req/s | requests ${count} | error rate ${(failRate * 100).toFixed(2)}%`,
    '',
  ].join('\n');

  return {
    stdout: text,
    [`loadtest/results/${name}-${vus}vus.json`]: JSON.stringify(data, null, 2),
  };
}
