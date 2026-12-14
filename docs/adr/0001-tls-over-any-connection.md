# 1. TLS over any connection, with the system's library

## Status

Accepted (#4).

## Context

- TLS is needed over TCP, and later over tunnels such as HTTP proxies.
- A virtual thread that blocks inside a C library blocks its OS thread.
- macOS offers two TLS libraries. Secure Transport is deprecated and ends at TLS 1.2. Network.framework supports
  TLS 1.3, but owns the socket and calls back on its own threads.
- TLS may have to send while reading: to answer a key update (1.3) or a renegotiation (1.2).

## Decision

1. The TLS library only encrypts and decrypts in memory. All I/O goes through a `Connection`, not through the library.
2. macOS Native uses Secure Transport. Ruled out for now: Network.framework (#6), and OpenSSL, which macOS does not
   ship.
3. The Security framework is loaded at runtime. Ruled out: linking it, which every user's build would have to configure.
4. Reading never sends. An answer to a key update waits for the next write; a renegotiation is refused.
5. `close` does not send a goodbye. Ruled out: sending one, which can block.

## Consequences

- One flow for reading, writing and locking serves all platforms.
- macOS Native cannot reach servers that only accept TLS 1.3.
- Servers that ask for a client certificate through renegotiation do not work.
- A caller that wants to say goodbye calls `shutdownOutput` before `close`.
- Programs on Linux need the OpenSSL 3 development files to build.
