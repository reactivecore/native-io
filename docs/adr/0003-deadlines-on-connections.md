# 3. Deadlines on connections

## Status

Accepted.

## Context

- A server has to give up on peers that stay idle or are slow, without additional threads for each call.
- One read over TLS or HTTP can take many reads of the socket.
- Who sets a limit and who reads are often different parties: the server limits a request, while the handler of an
  endpoint reads its body.

## Decisions

### 1. What does a limit measure?

- Options:
  - A timeout that starts again with each call, as `java.net.Socket` has: a peer that sends single bytes never runs
    into it.
  - A deadline, a point in time for all calls until it is replaced: bounds a whole request, however it is read.
- Decision: a deadline for reads and one for writes.

### 2. Where are deadlines set?

- Options:
  - A parameter of each call: every layer in between, such as TLS and HTTP, has to pass it on.
  - Readable and writable properties of the connection: layers in between need no change.
- Decision: properties of the connection.

### 3. Does a passed deadline fail calls that would not have to wait?

- Options:
  - Only calls that wait fail: a peer that keeps a buffer filled is never stopped.
  - Every call fails once the deadline has passed.
- Decision: every call fails.

### 4. How do `accept` and connecting take their limits?

- Options:
  - Properties, as for reads and writes: there are no layers in between that would need them.
  - A deadline parameter of `accept`, and a timeout in the options of connecting, which are reused for many
    connections.
- Decision: a deadline parameter for `accept`, a timeout for connecting.

## Consequences

- Layers such as HTTP work with deadlines without knowing them.
- A deadline stays until it is replaced; one that was forgotten ends a later call.
- A connection that is closed for being idle needs a new deadline for each request.
