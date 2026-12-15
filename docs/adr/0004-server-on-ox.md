# 4. HTTP server on Ox, in its own module

## Status

Accepted.

## Context

- The server runs a handler per request on a virtual thread, interrupts it when the client disconnects, and stops
  gracefully or at once. These need structured concurrency: forks that end with their scope, races, and cancellation.
- The tapir integration builds on Ox anyway; tapir's synchronous servers do as well.
- The HTTP/1.1 layer stays usable without Ox, also for clients.

## Decision

1. The server is a module `server` on top of `http`, and the only one that depends on Ox. Ruled out: the server in
   `http`, which would bring Ox to every user of the protocol.
2. The server runs in the caller's Ox scope; ending the scope stops it at once. Ruled out: a server that owns its
   threads and needs an explicit stop in every case.
3. Ox forks, races and scopes do the concurrency. Ruled out: own management of virtual threads.

## Consequences

- Users of the server need Ox, which is published for the JVM and for Scala Native.
- A test stops a server by ending the scope it runs in.
- `http` exposes some methods to the server only, through package-private access.
