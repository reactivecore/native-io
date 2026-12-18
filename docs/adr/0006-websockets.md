# 6. WebSockets

## Status

Accepted.

## Context

- RFC 6455 WebSockets start with an HTTP/1.1 request, which the server answers with `101 Switching Protocols`; the
  connection then carries frames in both directions.
- tapir describes WebSocket endpoints with sttp's frame types (`sttp.ws.WebSocketFrame`) and runs them with an Ox
  `Flow` on its synchronous servers.
- The HTTP/1.1 layer is used for plain clients as well, and depends only on sttp-model.
- The server watches for client disconnects by reading from the connection while a handler runs.

## Decisions

### 1. Where do WebSockets live?

- Options:
  - In `http`: no further module, but every user of the HTTP layer gets sttp's WebSocket types.
  - In a module `http-ws` on top of `http`, with only a generic switch of protocols in `http` and `server`.
- Decision: a module `http-ws`; the HTTP layer stays small for clients that need no WebSockets.

### 2. Which frame types?

- Options:
  - Own types: no dependency, but tapir's frames need converting.
  - sttp's `WebSocketFrame`: one more sttp module, the types tapir uses.
- Decision: sttp's frames.

### 3. What does the WebSocket API look like?

- Options:
  - sttp's `WebSocket[Identity]` trait: familiar helpers such as `receiveText`, but monad and header members that
    tapir does not need.
  - An own blocking class with `receive`, `send` and `close`, on frames, with fragments as sttp represents them.
- Decision: an own class; sttp's trait can be added on top later.

### 4. What does the server hand over after a switch of protocols?

- Options:
  - A new type with read and write only: minimal, but closing and deadlines need extra members.
  - A `Connection`, reading first what the HTTP layer received ahead: deadlines and closing come with it.
- Decision: a `Connection`.

### 5. How does a switched connection end when the server stops?

- Options:
  - Wait for the `shutdownTimeout`, as for requests: a WebSocket rarely ends by itself, so every stop waits the full
    time.
  - Interrupt the handler at once; the WebSocket answers an interrupt with a close frame (1001, going away).
- Decision: interrupt at once.

### 6. Where does a tapir endpoint with a WebSocket body answer the handshake?

- Options:
  - In the response body, which then needs the request: every response body gets an argument only WebSockets use.
  - In the interpreter, which has the request: a WebSocket body is marked as such and gets the accepting head.
- Decision: in the interpreter, as tapir's Netty server does in its handler.

### 7. When does tapir learn that a WebSocket response is complete?

- Options:
  - When the WebSocket ends: metrics and logs of a long-lived WebSocket appear only at its end.
  - When the protocol is switched, as with tapir's Netty server.
- Decision: when the protocol is switched.

## Consequences

- The disconnect watcher stops before a switch; afterwards the protocol on the connection notices a disconnect.
- Messages are limited by `WebSocketOptions`; compression (`permessage-deflate`) is not supported.
- Scala Native's javalib has no `MessageDigest`; the handshake brings its own SHA-1.
