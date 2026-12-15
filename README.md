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
| `http` | HTTP/1.1 for servers and clients | `net.reactivecore.nativeio.http` |
| `server` | HTTP server on Ox | `net.reactivecore.nativeio.http.server` |

Design decisions are recorded in [docs/adr](docs/adr).

## Build and test

Needs a JDK and sbt 2, for Scala Native also clang, and on Linux the OpenSSL 3 development files. The TLS tests run the
`openssl` command.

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

## Third-party material

Licenses are in [docs/licenses](docs/licenses).

- `llhttp`: test cases in `LlhttpSpec`.
