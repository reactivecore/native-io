#!/bin/sh
# Runs the Autobahn test suite against our SIDE (server or client) on PLATFORM (jvm or native) with Docker,
# prints the results per behaviour and fails if a case failed. Compression cases (12.*, 13.*) are left out.
# Environment: SERVER_PORT of our server (9002), FUZZER_PORT of the suite's server (9001).
# Specs, logs and HTML reports go to tmp/autobahn/.
set -eu

side="${1:-}"
platform="${2:-}"
server_port="${SERVER_PORT:-9002}"
fuzzer_port="${FUZZER_PORT:-9001}"
image="crossbario/autobahn-testsuite"

root=$(cd "$(dirname "$0")/.." && pwd)
out="$root/tmp/autobahn"
cd "$root"
mkdir -p "$out"

case "$platform" in
  jvm)
    sbt --batch autobahnJVM/classpathFile
    set -- java -cp "$(cat tmp/rc-native-io-autobahn-classpath)" net.reactivecore.nativeio.autobahn.Autobahn
    ;;
  native)
    sbt --batch autobahnNative/nativeLink
    set -- "$(find target/out -type f -path '*/rc-native-io-autobahn/rc-native-io-autobahn')"
    ;;
  *)
    echo "usage: autobahn/run.sh server|client jvm|native" >&2
    exit 2
    ;;
esac

docker_run() {
  docker run --platform linux/amd64 -e PYTHONUNBUFFERED=1 -v "$out:/autobahn" "$@"
}

# Waits until $1 answers on port $2, or ends the script if process $3 ended.
await() {
  until curl -s -o /dev/null "http://127.0.0.1:$2/"; do
    if ! kill -0 "$3" 2> /dev/null; then
      echo "The $1 ended." >&2
      exit 1
    fi
    sleep 0.5
  done
}

case "$side" in
  server)
    reports="$out/reports/servers"
    rm -rf "$reports"
    cat > "$out/fuzzingclient.json" << EOF
{
  "outdir": "/autobahn/reports/servers",
  "servers": [{ "agent": "rc-native-io-$platform", "url": "ws://host.docker.internal:$server_port" }],
  "cases": ["*"],
  "exclude-cases": ["12.*", "13.*"],
  "exclude-agent-cases": {}
}
EOF
    "$@" server "$server_port" > "$out/server-$platform.log" 2>&1 &
    pid=$!
    trap 'kill "$pid" 2>/dev/null || true' EXIT
    await server "$server_port" "$pid"
    docker_run --rm --add-host=host.docker.internal:host-gateway "$image" \
      wstest -m fuzzingclient -s /autobahn/fuzzingclient.json
    ;;
  client)
    reports="$out/reports/clients"
    rm -rf "$reports"
    cat > "$out/fuzzingserver.json" << EOF
{
  "url": "ws://127.0.0.1:9001",
  "outdir": "/autobahn/reports/clients",
  "cases": ["*"],
  "exclude-cases": ["12.*", "13.*"],
  "exclude-agent-cases": {}
}
EOF
    container=$(docker_run -d --rm -p "$fuzzer_port:9001" "$image" \
      wstest -m fuzzingserver -s /autobahn/fuzzingserver.json)
    trap 'docker stop "$container" > /dev/null 2>&1 || true' EXIT
    until curl -s -o /dev/null "http://127.0.0.1:$fuzzer_port/"; do
      if [ -z "$(docker ps -q --filter "id=$container")" ]; then
        echo "The fuzzing server ended." >&2
        exit 1
      fi
      sleep 0.5
    done
    "$@" client 127.0.0.1 "$fuzzer_port" > "$out/client-$platform.log" 2>&1
    ;;
  *)
    echo "usage: autobahn/run.sh server|client jvm|native" >&2
    exit 2
    ;;
esac

echo
echo "== Autobahn, $side, $platform: cases per behaviour"
jq -r '[.[][] | .behavior] | group_by(.) | map("\(.[0]): \(length)") | .[]' "$reports/index.json"
failed=$(jq -r '.[] | to_entries[] | select(.value.behavior == "FAILED" or .value.behaviorClose == "FAILED") | .key' \
  "$reports/index.json")
if [ -n "$failed" ]; then
  echo "Failed cases: $(echo "$failed" | sort -V | tr '\n' ' ')"
  echo "Report: $reports/index.html"
  exit 1
fi
echo "No case failed. Report: $reports/index.html"
