# 2. Own HTTP/1.1 layer with a strict parser

## Status

Accepted.

## Context

- The goal of this library, a direct-style server for tapir endpoints, needs HTTP/1.1 on a `Connection`, blocking, on
  the JVM and Scala Native. Clients should be able to use the same code.
- Existing implementations are JVM-only (Apache HttpCore, Helidon), built on an effect system (http4s Ember), or not
  available as a library (wvlet/uni). sttp leaves HTTP to libcurl on Scala Native.
- Two parties that disagree about where a message ends allow request smuggling.

## Decisions

### 1. Whose HTTP/1.1 implementation?

- Options:
  - An existing library: none runs blocking on a `Connection` on both platforms.
  - A C parser such as llhttp: proven, but needs C glue files and covers only parsing.
  - An own implementation in `http/`, on `core/` and `sttp-model` only: more code to own, but fits both platforms.
- Decision: an own implementation, without a dependency on Ox.

### 2. Shared or separate code for client and server?

- Options:
  - Separate code per side, as in Helidon: each side simpler, but framing rules exist twice.
  - One reader and writer for heads and bodies; client and server connection only add the order of messages.
- Decision: one reader and writer for both sides.

### 3. How strict is the parser?

- Options:
  - Lenient, repairing what RFC 9112 allows to repair: accepts more peers, but leaves room for request smuggling.
  - Strict: whatever leaves the end of a message open to interpretation is refused, such as several `Content-Length`
    headers, even with equal values, `Content-Length` with `Transfer-Encoding`, or a bare LF.
- Decision: strict, without a lenient mode.

### 4. What type has the request target?

- Options:
  - sttp's `Uri`: parsed and convenient, but links libidn2 on Scala Native when parsing.
  - A `String`: no dependency; parsing is left to the user.
- Decision: a `String`.

### 5. How is a response body sent?

- Options:
  - Passing a `ByteReader` the server reads from: simple for stored content, but does not fit generated output such
    as server-sent events.
  - Writing to a `BodyWriter`: fits any output.
- Decision: a `BodyWriter`.

### 6. What happens to a request body whose client waits for `100 Continue` when the response starts?

- Options:
  - Always give the body up and close the connection: simple, but a streamed response that reads the body while it
    is written, such as an echo, never gets it.
  - Always send `100 Continue` first: the body stays readable, but the client sends a body nobody asked for.
  - Give it up for a complete response, send `100 Continue` first for a streamed one: a complete response cannot
    read the body any more, a streamed one may.
- Decision: by the kind of response, as tapir expects of its servers.

### 7. Where are multipart bodies read and written?

- Options:
  - In the `tapir` module, its only user so far: less public API, but handlers and a later client would need their
    own.
  - In `http`, streaming and independent of tapir: one implementation for servers, clients and the tapir adapter.
- Decision: in `http`, with the same strictness as the parser: a line in a part that starts with the delimiter is
  refused.

## Consequences

- Some peers that browsers or curl tolerate are refused, for example servers with an empty line before the status line.
- A server cannot switch to another protocol yet; WebSockets need that.
- HTTP/1.0 works, with one request per connection.
- Trailers are checked and dropped; there is no way to read them.
- `Transfer-Encoding` other than `chunked` is not supported; compression belongs into `Content-Encoding`.
