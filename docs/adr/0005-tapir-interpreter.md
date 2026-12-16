# 5. tapir interpreter on the own server

## Status

Accepted.

## Context

- tapir's synchronous servers are JVM-only; `tapir-server` itself is published for Scala Native.
- An interpreter supplies tapir with the request, a way to read bodies, a type for response bodies and a way to send a
  response.
- Request URIs in tapir are sttp `Uri`s. On Scala Native, sttp renders hosts with libidn2.
- The interpreter is extended later by streaming bodies (Ox `Flow`), server-sent events and files.

## Decisions

### 1. What type has a response body inside the interpreter?

- Options:
  - An `InputStream`, as tapir's interpreter for Níma uses: simple for bodies held in memory, but generated output
    such as server-sent events needs an extra thread or pipe.
  - A function that writes the body to the response's `BodyWriter`, with its length when known: fits stored and
    generated bodies alike.
- Decision: a writing function.

### 2. Is libidn2 acceptable for the `tapir` module on Native?

- Options:
  - Accept it: the system library must be present when building and running on Native.
  - Replace sttp's IDN conversion through our own symbol: relies on sttp internals and linker details.
  - Contribute an ASCII-only fallback to sttp-model: clean, but depends on its maintainers.
- Decision: accept it for now; it can be removed once sttp-model offers a way around it.

### 3. How does `startAndWait` stop on interruption?

- Options:
  - Run the server in a scope on the calling thread: an interruption ends the scope, which stops the server at once.
  - Run the server's scope on a thread of its own; the calling thread waits and, when interrupted, stops the server
    gracefully before ending the scope.
- Decision: a scope on a thread of its own, as tapir's Netty server stops gracefully as well.

### 4. When are the chunks of a streaming response body flushed?

- Options:
  - After each chunk of the flow: server-sent events and other live output reach the client at once, at the cost of a
    write per chunk.
  - When the write buffer is full: fewer writes, but a slow flow holds its output back.
  - Per endpoint, chosen by the user: both, but an option tapir's other servers do not have.
- Decision: after each chunk, as tapir's Netty server does; a flow that wants fewer writes emits larger chunks.

## Consequences

- Streaming bodies fit the same response type.
- Users of the `tapir` module on Native need libidn2 installed, also in CI.
- A request without a matching endpoint gets `404 Not Found` unless an interceptor answers it.
