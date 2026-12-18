# rc-native-io

Scala library for IO routines backed by virtual threads: a call that would block parks the virtual thread instead of an
OS thread. Backends are kqueue (macOS) and epoll (Linux) on Scala Native, and `java.nio` on the JVM; the same tests pass
on both.

The goal is a direct-style server for tapir endpoints that runs on the JVM and on Scala Native.

## Modules

sbt cross projects, each with `shared`, `jvm` and `native` directories as needed:

| Module | Content | Package |
|---|---|---|
| `core` | Connections, listener, TLS client | `net.reactivecore.nativeio` |
| `http` | HTTP/1.1 for servers and clients, multipart bodies | `net.reactivecore.nativeio.http` |
| `server` | HTTP server on Ox | `net.reactivecore.nativeio.http.server` |
| `http-ws` | WebSockets for servers and clients | `net.reactivecore.nativeio.http.websocket` |
| `tapir` | Server for tapir endpoints | `net.reactivecore.nativeio.tapir` |

Design decisions are recorded in [docs/adr](docs/adr).

## Example

A tapir endpoint on the JVM or Scala Native, with logic in direct style:

```scala
import sttp.tapir._
import net.reactivecore.nativeio.tapir.NativeIoSyncServer

val hello = endpoint.get.in("hello").in(query[String]("name")).out(stringBody).handleSuccess(name => s"Hello, $name!")

@main def run(): Unit = NativeIoSyncServer().port(8080).addEndpoint(hello).startAndWait()
```

`start()` runs the server in the current Ox scope instead; it stops at once when the scope ends.

Streaming bodies are Ox flows: `streamBinaryBody(OxStreams)(…)`, and `serverSentEventsBody` for server-sent events.
A WebSocket endpoint, `webSocketBody[…](OxStreams)`, answers with a pipe `Flow[REQ] => Flow[RESP]`; its limits are
the `webSocket` options of `NativeIoSyncServerOptions`. Frames are read as the pipe consumes its input, so a pipe that
ignores it no longer answers pings or close frames once a few messages are waiting.
File bodies of requests and file parts of multipart requests are written to temporary files, which are deleted once
the request is answered; `createFile` and `deleteFile` of `NativeIoSyncServerOptions` change how.

## Build and test

Needs a JDK and sbt 2, for Scala Native also clang, on Linux the OpenSSL 3 development files, and for the `tapir` module
libidn2 (`libidn2-dev` on Linux, `brew install libidn2` on macOS). The TLS tests run the `openssl` command.

```bash
sbt test                 # JVM and Native
sbt coreJVM/test         # one module, JVM only
sbt coreNative/test      # one module, Native only
sbt "coreJVM/testOnly net.reactivecore.nativeio.VirtualThreadSpec"
sbt lint                 # scalafmt
sbt lintCheck            # formatting check without changes, as CI runs it
```

sbt 2's thin client takes one argument: chain commands as `sbt "clean; test"`.

CI (`.gitlab-ci.yml`) runs `lintCheck` and `test` on Linux (image from `ci/Dockerfile`) and on the `macos` runner. To run
the Linux job locally:

```bash
docker build -f ci/Dockerfile -t rc-native-io-builder .
docker run --rm -v "$PWD":/src:ro rc-native-io-builder \
  sh -c 'cp -r /src /work && cd /work && rm -rf target project/target tmp && sbt --server --batch "lintCheck; test"'
```

## Load test

`loadtest/run.sh jvm|native` starts the server of the `loadtest` module, puts it under load with
[wrk](https://github.com/wg/wrk) (10 000 keep-alive connections for 60 s) and prints OS threads, resident memory,
requests per second, latency and errors. `CONNECTIONS`, `THREADS` (of wrk), `DURATION` and `PORT` change the defaults;
logs go to `tmp/loadtest/`. On CI it is the manual job `loadtest:linux`. Locally, in the CI image:

```bash
docker run --rm --ulimit nofile=65536:65536 -v "$PWD":/src:ro rc-native-io-builder \
  sh -c 'cp -r /src /work && cd /work && rm -rf target project/target tmp && loadtest/run.sh jvm'
```

On macOS the listen backlog is capped at 128 (`kern.ipc.somaxconn`); connections beyond it are reset.

On Scala Native the heap has no upper limit unless one is set, and under load it grows until the system runs out of
memory. The load test server sets 1 GiB in its build
(`nativeConfig ~= (_.withGarbageCollectorConfig(_.withMaxHeapSize(MemorySize.gb(1))))`); an application sets its own,
or `GC_MAXIMUM_HEAP_SIZE` at run time.

Results on Linux aarch64 in Docker (4 CPUs, 7.7 GiB), `GET /hello` with a JSON response, wrk with 8 threads:

| Platform | Connections | Duration | Requests/s | p50     | p99     | OS threads | Resident memory, highest | Errors |
|----------|------------:|---------:|-----------:|--------:|--------:|-----------:|-------------------------:|--------|
| JVM      |         100 |     20 s |     53 026 | 1.53 ms | 14.2 ms |         29 |                  345 MiB | none   |
| Native   |         100 |     20 s |     64 335 | 1.41 ms | 6.09 ms |         25 |                  172 MiB | none   |
| JVM      |      10 000 |     60 s |     48 355 |  232 ms |  415 ms |         29 |                  865 MiB | none   |
| Native   |      10 000 |     60 s |     31 659 |  300 ms |  859 ms |         24 |                1 096 MiB | none   |

## Autobahn test suite

`autobahn/run.sh server|client jvm|native` runs the [Autobahn test suite](https://github.com/crossbario/autobahn-testsuite)
with Docker against the programs of the `autobahn` module: a tapir echo endpoint, or an echo client of `http-ws`. It
prints the cases per behaviour and fails if one failed; reports go to `tmp/autobahn/`. The compression cases (12.\*,
13.\*) are left out (#21). The image is built for amd64 only; under emulation, a case with a 0.5 s limit fails now and
then.

## Third-party material

Licenses are in [docs/licenses](docs/licenses).

- `llhttp`: test cases in `LlhttpSpec`.
