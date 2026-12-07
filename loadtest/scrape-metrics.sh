#!/usr/bin/env bash
# Samples JVM, Tomcat and Hikari metrics from /actuator/prometheus every 2 s into a CSV,
# so you can see what happened inside the JVM during a k6 run. Ctrl+C to stop.
# Usage: loadtest/scrape-metrics.sh loadtest/results/transfer-500vus-metrics.csv
set -euo pipefail
OUT="${1:-loadtest/results/metrics.csv}"
URL="${BASE_URL:-http://localhost:8080}/actuator/prometheus"

# Sum of all series whose line starts with the given prefix (labels included)
val() { awk -v k="$1" 'index($0, k) == 1 { s += $NF; n++ } END { if (n) printf "%.3f", s; else printf "" }' <<< "$m"; }

echo "time,tomcat_busy_threads,hikari_active,hikari_pending,jvm_threads_live,heap_used_mb,gc_pause_total_s,process_cpu" > "$OUT"
while true; do
  m=$(curl -s "$URL" || true)
  heap=$(val 'jvm_memory_used_bytes{area="heap"')
  echo "$(date +%H:%M:%S),$(val 'tomcat_threads_busy_threads{'),$(val 'hikaricp_connections_active{'),$(val 'hikaricp_connections_pending{'),$(val 'jvm_threads_live_threads '),${heap:+$(awk "BEGIN{printf \"%.0f\", $heap/1048576}")},$(val 'jvm_gc_pause_seconds_sum{'),$(val 'process_cpu_usage ')" | tee -a "$OUT"
  sleep 2
done
