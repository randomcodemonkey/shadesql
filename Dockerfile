# Build the SPA into the backend's static resources.
FROM node:22-alpine AS web
ARG VERSION=dev
ARG COMMIT=unknown
WORKDIR /src/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN VITE_APP_VERSION="$VERSION" VITE_APP_COMMIT="$COMMIT" npm run build

# Build the jar.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml ./
RUN mvn -q -DskipTests dependency:go-offline
COPY src ./src
COPY --from=web /src/src/main/resources/static ./src/main/resources/static
RUN mvn -q -DskipTests package

# Runtime: JRE, all three PostgreSQL majors with TimescaleDB and pg_partman, plus ZFS tools.
# TIMESCALEDB=apache (default) installs the PGDG +dfsg packages (Apache-2.0).
# TIMESCALEDB=community installs the TimescaleDB Community Edition packages
# (Timescale License) from the Timescale apt repository instead.
FROM debian:trixie-slim
ARG TIMESCALEDB=apache
ENV DEBIAN_FRONTEND=noninteractive
RUN case "$TIMESCALEDB" in apache|community) ;; *) echo "TIMESCALEDB must be apache or community" >&2; exit 1 ;; esac \
    && echo 'exit 101' > /usr/sbin/policy-rc.d \
    && sed -i 's/^Components: main$/Components: main contrib/' /etc/apt/sources.list.d/debian.sources \
    && apt-get update \
    && apt-get install -y --no-install-recommends \
         ca-certificates curl gnupg openjdk-21-jre-headless zfsutils-linux procps \
    && curl -fsSL https://www.postgresql.org/media/keys/ACCC4CF8.asc \
         | gpg --dearmor -o /usr/share/keyrings/pgdg.gpg \
    && echo "deb [signed-by=/usr/share/keyrings/pgdg.gpg] https://apt.postgresql.org/pub/repos/apt trixie-pgdg main" \
         > /etc/apt/sources.list.d/pgdg.list \
    && if [ "$TIMESCALEDB" = community ]; then \
         curl -fsSL https://packagecloud.io/timescale/timescaledb/gpgkey \
           | gpg --dearmor -o /usr/share/keyrings/timescaledb.gpg; \
         echo "deb [signed-by=/usr/share/keyrings/timescaledb.gpg] https://packagecloud.io/timescale/timescaledb/debian trixie main" \
           > /etc/apt/sources.list.d/timescaledb.list; \
       fi \
    && apt-get update \
    && if [ "$TIMESCALEDB" = community ]; then \
         timescaledb_packages="timescaledb-2-postgresql-16 timescaledb-2-postgresql-17 timescaledb-2-postgresql-18"; \
       else \
         timescaledb_packages="postgresql-16-timescaledb postgresql-17-timescaledb postgresql-18-timescaledb"; \
       fi \
    && apt-get install -y --no-install-recommends \
         postgresql-16 postgresql-16-partman \
         postgresql-17 postgresql-17-partman \
         postgresql-18 postgresql-18-partman \
         $timescaledb_packages \
    && rm -rf /var/lib/apt/lists/* /usr/sbin/policy-rc.d

WORKDIR /app
COPY --from=build /src/target/shadesql-*.jar /app/shadesql.jar
COPY LICENSE THIRD_PARTY_NOTICES.md /app/
COPY entrypoint.sh /app/entrypoint.sh
RUN chmod +x /app/entrypoint.sh

ENV SHADESQL_DATA_DIR=/data
VOLUME /data
EXPOSE 8090 8091 5432
ENTRYPOINT ["/app/entrypoint.sh"]
