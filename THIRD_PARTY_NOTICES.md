# Third-party notices

ShadeSQL is licensed under the MIT License (see `LICENSE`). That license
applies only to ShadeSQL's own source code and documentation.

The Docker image is an aggregate of ShadeSQL and the third-party software
listed below. Each component remains under its own license; the MIT license
does not apply to it, and this file does not relicense it.

Full license texts for the Debian packages in the image are installed at
`/usr/share/doc/<package>/copyright`.

## Runtime image

| Component | License | Upstream |
| --- | --- | --- |
| PostgreSQL 16, 17 and 18 | PostgreSQL License | https://www.postgresql.org/about/licence/ |
| TimescaleDB (default build: PGDG `+dfsg` packages, TSL code removed) | Apache-2.0 | https://github.com/timescale/timescaledb / https://www.apache.org/licenses/LICENSE-2.0 |
| TimescaleDB Community Edition (optional `--timescaledb community` build) | Timescale License | https://github.com/timescale/timescaledb/blob/main/tsl/LICENSE-TIMESCALE |
| pg_partman | PostgreSQL License | https://github.com/pgpartman/pg_partman |
| OpenJDK 21 (headless JRE) | GPL-2.0 with Classpath Exception | https://openjdk.org/legal/gplv2+ce.html |
| zfsutils-linux | CDDL-1.0 | https://github.com/openzfs/zfs |
| Debian trixie-slim base system, including curl, gnupg, ca-certificates and procps | Various free software licenses (GPL, LGPL, MPL, curl and others) | https://www.debian.org/ |

The exact package versions are those installed by the Dockerfile from the
Debian and PostgreSQL apt repositories at image build time (and the Timescale
apt repository for Community Edition builds). Their source code is available
from those archives at the recorded versions (see `dpkg -l` in the image).

## Backend dependencies

The fat jar contains ShadeSQL and its Java dependencies, including:

| Component | License | Upstream |
| --- | --- | --- |
| Spring Boot and Spring Framework | Apache-2.0 | https://spring.io/projects/spring-boot |
| PostgreSQL JDBC driver | BSD-2-Clause | https://jdbc.postgresql.org/ |
| genus | Apache-2.0 | https://github.com/randomcodemonkey/genus |
| MCP Java SDK | MIT | https://github.com/modelcontextprotocol/java-sdk |
| Project Reactor | Apache-2.0 | https://projectreactor.io/ |

Transitive dependencies bundled by Spring Boot (Tomcat, Logback, Jackson,
Micrometer and others) keep their own licenses. Their metadata is available
from the Maven Central artifacts listed in `pom.xml`.

## Frontend bundle

The SPA is built from these npm packages and their transitive dependencies:

| Component | License | Upstream |
| --- | --- | --- |
| React, React DOM | MIT | https://github.com/facebook/react |
| React Router | MIT | https://github.com/remix-run/react-router |
| aurora (`@randomcodemonkey/aurora`) | MIT | https://github.com/randomcodemonkey/aurora |

The build-time Node.js and Maven toolchains are not included in the runtime
image.
