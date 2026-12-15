# 3. Deadlines on connections

## Status

Accepted.

## Context

- A server has to give up on peers that stay idle or are slow, without additional threads for each call.
- One read over TLS or HTTP can take many reads of the socket.
- Who sets a limit and who reads are often different parties: the server limits a request, while the handler of an
  endpoint reads its body.

## Decision

1. A connection has a deadline for reads and one for writes, each a point in time. Ruled out: a timeout that starts
   again with each call, as `java.net.Socket` has, because a peer that sends single bytes never runs into it.
2. They are readable and writable properties of the connection. Ruled out: a parameter of each call, which every layer
   in between would have to pass on.
3. Once a deadline has passed, calls fail even if they would not have to wait.
4. `accept` takes its deadline as a parameter, as no layers are in between. Connecting takes a timeout, as its options
   are reused for many connections.

## Consequences

- Layers such as HTTP work with deadlines without knowing them.
- A deadline stays until it is replaced; one that was forgotten ends a later call.
- A connection that is closed for being idle needs a new deadline for each request.
