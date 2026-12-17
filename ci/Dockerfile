FROM debian:trixie-slim AS builder

ENV DEBIAN_FRONTEND=noninteractive

RUN printf 'path-exclude /usr/share/doc/*\npath-exclude /usr/share/man/*\npath-exclude /usr/share/info/*\npath-exclude /usr/share/locale/*\n' \
      > /etc/dpkg/dpkg.cfg.d/01-nodoc

# OpenJDK runs sbt and the JVM tests; clang links the Scala Native tests against libssl and libidn2 (sttp's URIs);
# openssl is the TLS test server; wrk puts the load test server under load.
RUN apt-get update -yqq && apt-get install -yqq --no-install-recommends \
        build-essential clang curl ca-certificates git libidn2-dev libssl-dev openjdk-25-jdk-headless openssl wrk \
    && apt-get clean && rm -rf /var/lib/apt/lists/*

COPY ci/fetch-sbt.sh /tmp/fetch-sbt.sh
RUN /tmp/fetch-sbt.sh /opt && ln -s /opt/sbt/bin/sbt /usr/local/bin/sbt && rm /tmp/fetch-sbt.sh
