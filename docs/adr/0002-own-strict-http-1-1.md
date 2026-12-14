# 2. Own HTTP/1.1 layer with a strict parser

## Status

Accepted.

## Context

- The goal of this library, a direct-style server for tapir endpoints, needs HTTP/1.1 on a `Connection`, blocking, on
  the JVM and Scala Native. Clients should be able to use the same code.
- Existing implementations are JVM-only (Apache HttpCore, Helidon), built on an effect system (http4s Ember), or not
  available as a library (wvlet/uni). sttp leaves HTTP to libcurl on Scala Native.
- Two parties that disagree about where a message ends allow request smuggling.

## Decision

1. An own implementation in `http/`, on `core/` and `sttp-model` only. Ruled out: C parsers such as llhttp, which would
   need C glue files; a dependency on Ox.
2. One reader and writer for heads and bodies serves both sides; server and client connection only add the order of
   messages. Ruled out: separate code for client and server, as in Helidon.
3. Whatever leaves the end of a message open to interpretation is refused, also where RFC 9112 allows to repair it:
   several `Content-Length` headers, even with equal values, `Content-Length` with `Transfer-Encoding`, a bare LF.
   Ruled out: lenient modes.
4. The request target stays a `String`. Ruled out: sttp's `Uri`, which links libidn2 on Scala Native when parsing.
5. Response bodies are sent through a `BodyWriter`. Ruled out: passing a `ByteReader`, which does not fit generated
   output such as server-sent events.

## Consequences

- Some peers that browsers or curl tolerate are refused, for example servers with an empty line before the status line.
- A server cannot switch to another protocol yet; WebSockets need that.
- HTTP/1.0 works, with one request per connection.
- Trailers are checked and dropped; there is no way to read them.
- `Transfer-Encoding` other than `chunked` is not supported; compression belongs into `Content-Encoding`.
