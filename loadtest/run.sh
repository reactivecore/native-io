#!/bin/sh
# Puts the load test server of PLATFORM (jvm or native) under load with wrk and prints a summary.
# Environment: CONNECTIONS (default 10000), THREADS of wrk (8), DURATION (60s), PORT (8080).
# Logs and samples go to tmp/loadtest/.
set -eu

platform="${1:-}"
connections="${CONNECTIONS:-10000}"
threads="${THREADS:-8}"
duration="${DURATION:-60s}"
port="${PORT:-8080}"
url="http://127.0.0.1:$port/hello?name=load"

root=$(cd "$(dirname "$0")/.." && pwd)
out="$root/tmp/loadtest"
cd "$root"
mkdir -p "$out"

case "$platform" in
  jvm)
    sbt --batch loadtestJVM/classpathFile
    set -- java -cp "$(cat tmp/rc-native-io-loadtest-classpath)" net.reactivecore.nativeio.loadtest.LoadTestServer "$port"
    ;;
  native)
    sbt --batch loadtestNative/nativeLink
    set -- "$(find target/out -type f -path '*/rc-native-io-loadtest/rc-native-io-loadtest')" "$port"
    ;;
  *)
    echo "usage: loadtest/run.sh jvm|native" >&2
    exit 2
    ;;
esac

ulimit -n 65536

"$@" > "$out/server-$platform.log" 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT

until curl -sf "$url" > /dev/null; do
  if ! kill -0 "$pid" 2> /dev/null; then
    echo "The server ended:" >&2
    cat "$out/server-$platform.log" >&2
    exit 1
  fi
  sleep 0.5
done

# Prints the OS threads and the resident memory in KiB of process $1.
sample() {
  if [ -r "/proc/$1/status" ]; then
    awk '/^Threads:/ { t = $2 } /^VmRSS:/ { r = $2 } END { print t, r }' "/proc/$1/status"
  else
    echo "$(ps -M -p "$1" | tail -n +2 | wc -l | tr -d ' ') $(ps -o rss= -p "$1" | tr -d ' ')"
  fi
}

idle=$(sample "$pid")
while kill -0 "$pid" 2> /dev/null; do
  sample "$pid"
  sleep 1
done > "$out/samples-$platform" &
sampler=$!

wrk -t "$threads" -c "$connections" -d "$duration" --timeout 10s --latency "$url" | tee "$out/wrk-$platform.txt"
kill "$sampler"
wait "$sampler" 2> /dev/null || true
loaded=$(awk '$1 > t { t = $1 } $2 > r { r = $2 } END { print t, r }' "$out/samples-$platform")

echo
echo "== $platform, $(uname -sm), $connections connections, $duration"
echo "$idle" | awk '{ printf "Idle:        %d OS threads, %.0f MiB resident\n", $1, $2 / 1024 }'
echo "$loaded" | awk '{ printf "Under load:  %d OS threads, %.0f MiB resident (highest)\n", $1, $2 / 1024 }'
awk '
  /Requests\/sec/ { rate = $2 }
  /^ +50%/        { p50 = $2 }
  /^ +99%/        { p99 = $2 }
  /Socket errors|Non-2xx/ { sub(/^ +/, ""); errors = errors (errors ? "; " : "") $0 }
  END {
    printf "Requests/s:  %s\nLatency:     p50 %s, p99 %s\nErrors:      %s\n", rate, p50, p99, errors ? errors : "none"
  }
' "$out/wrk-$platform.txt"
