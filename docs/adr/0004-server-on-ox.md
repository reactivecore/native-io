# 4. HTTP server on Ox, in its own module

## Status

Accepted.

## Context

- The server runs a handler per request on a virtual thread, interrupts it when the client disconnects, and stops
  gracefully or at once. These need structured concurrency: forks that end with their scope, races, and cancellation.
- The tapir integration builds on Ox anyway; tapir's synchronous servers do as well.
- The HTTP/1.1 layer stays usable without Ox, also for clients.

## Decisions

### 1. Where does the server live?

- Options:
  - In `http`: one module less, but every user of the protocol gets Ox.
  - In a module `server` on top of `http`, the only one that depends on Ox.
- Decision: its own module `server`.

### 2. Who owns the server's threads?

- Options:
  - The server itself: it works without a scope, but needs an explicit stop in every case, also after a failure.
  - The caller's Ox scope: ending the scope stops the server at once.
- Decision: the caller's scope; a graceful stop is offered in addition.

### 3. What does the concurrency?

- Options:
  - Own management of virtual threads: no dependency, but cancellation and races written by hand.
  - Ox forks, races and scopes.
- Decision: Ox.

### 4. When does a client disconnect interrupt a handler?

- Options:
  - Always: each request races its handler against a watcher of the connection. Every request pays for a second
    fork and an interruption; on Scala Native, where an exception with its stack trace is expensive, this caps the
    server at a few thousand requests per second.
  - After a delay: a handler that is still running after `disconnectWatchDelay` gets the watcher. Short requests
    pay for one fork; a disconnect during the delay shows up only when the handler reads the body or writes the
    response.
  - Never: the cheapest, but a long handler of a gone client runs to its end.
- Decision: after a delay, by default one second: long handlers, such as streams, are still interrupted, at little
  cost for the others.

## Consequences

- Users of the server need Ox, which is published for the JVM and for Scala Native.
- A test stops a server by ending the scope it runs in.
- What the server needs from `http` is public, so other servers can be built on it as well.
