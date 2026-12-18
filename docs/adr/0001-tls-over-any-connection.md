# 1. TLS over any connection, with the system's library

## Status

Accepted.

## Context

- TLS is needed over TCP, and later over tunnels such as HTTP proxies.
- A virtual thread that blocks inside a C library blocks its OS thread.
- macOS offers two TLS libraries. Secure Transport is deprecated and ends at TLS 1.2. Network.framework supports
  TLS 1.3, but owns the socket and calls back on its own threads.

## Decisions

### 1. How does TLS reach the network?

- Options:
  - The TLS library does its own I/O on a socket: only works over TCP, and blocks the OS thread inside C code.
  - The library only encrypts and decrypts in memory; all I/O goes through a `Connection`: works over any connection
    and with virtual threads, but the I/O loop is our own.
- Decision: in memory, through a `Connection`.

### 2. Which TLS library on macOS Native?

- Options:
  - Secure Transport: shipped with macOS and works in memory, but deprecated and limited to TLS 1.2.
  - Network.framework: TLS 1.3, but owns the socket and calls back on its own threads.
  - OpenSSL: TLS 1.3 and the same code as on Linux, but macOS does not ship it.
- Decision: Secure Transport for now, the only one that fits decision 1 without an extra installation.

### 3. What does a read do when TLS asks for an answer?

- Options:
  - Send the answer from within the read: a read can then block on writing, and races with concurrent writes.
  - Never send while reading: a key update is answered with the next write; a renegotiation is refused.
- Decision: never send while reading.

### 4. Does `close` send a goodbye (`close_notify`)?

- Options:
  - Send it: the peer learns of an orderly end, but `close` can block.
  - Do not send it: `close` never blocks.
- Decision: `close` does not send it.

## Consequences

- One implementation serves all platforms.
- macOS Native cannot reach servers that only accept TLS 1.3.
- Servers that ask for a client certificate through renegotiation do not work.
- A caller that wants to say goodbye calls `shutdownOutput` before `close`.
- Programs on Linux need the OpenSSL 3 development files to build.
