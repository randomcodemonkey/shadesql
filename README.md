# ShadeSQL

PostgreSQL databases you can snapshot, fork and promote, all from one container.
Every database (and every fork) is its own PostgreSQL instance inside the
service container; ZFS snapshots and clones make the copies copy-on-write. A
protocol proxy routes client connections by the database name in the URL.

Java 21 / Spring Boot 4 on [genus](https://github.com/randomcodemonkey/genus), React on [aurora](https://github.com/randomcodemonkey/aurora).

## What it does

- **Databases** - create a PostgreSQL 16, 17 or 18 instance with timescaledb,
  pg_partman and pg_stat_statements available. Each gets a private data
  directory, a loopback port and a generated owner role.
- **Snapshots** - atomic ZFS snapshot of the data directory (the database is
  stopped for a moment for a consistent copy).
- **Forks** - `zfs clone` of a snapshot into a new database with its own
  PostgreSQL process. Blocks are shared until either side writes.
- **Promote** - make a fork's data the master database. The old master is moved
  to the archive, the fork's dataset is renamed into its place, and the master's
  connection name keeps working.
- **Import** - create a shade from an existing remote PostgreSQL 16, 17 or 18
  database. The version is detected, then `pg_dump`/`pg_restore` copy schema and
  data into the new local database; imported objects are handed to the local
  owner role. Remote credentials are used for the dump and not stored.
- **Users** - list, create, reset the password of and drop login roles on a
  database. The generated owner role and password are on the overview tab.
- **MCP** - optional streamable HTTP endpoint for agents: create, fork,
  promote, snapshot and inspect databases, get temporary connection URLs, and
  run analytics. Disabled until an API key exists; keys are managed in the UI.
- **Tables** - tables with estimated rows, heap, index and total size; indexes;
  foreign keys.
- **Logs** - follow one instance's postgres log over SSE.
- **Sessions** - the login cookie and server session last 30 days, and the
  security session is written to `/data/sessions/SESSIONS.ser` so a service or
  container restart does not sign you out.
- **Analytics mode** - capture a baseline of `pg_stat_statements`, table and
  index counters for 5 minutes (configurable), then write a report: statements
  with calls, mean, max and total time, sequential-scan tables, missing-index
  candidates and indexes that saw no reads. It also plans the top statements
  with `EXPLAIN (GENERIC_PLAN)` and lists the queries that sequentially scan a
  table with no index scan on it.

## Connect

The admin UI is on `http://host:4545` (login `admin` / `admin` by default).
The PostgreSQL proxy is on host port `4546`; inside the container it is 5432.

```sh
psql 'postgresql://demo:<password>@host:4546/demo'
```

The database name in the URL is the shade name. The proxy reads the startup
packet, finds the matching instance, rewrites the database field to the
instance's internal database and pipes the bytes. It does not parse SQL and does
not terminate TLS (it answers SSLRequest with "no"). A connection to an unknown
database gets PostgreSQL error `3D000`.

## MCP

The MCP endpoint is `http://host:4545/mcp` and uses streamable HTTP. It stays
disabled (HTTP 404) until at least one API key exists. Create and revoke keys on
the **MCP** page; a token is shown once and only its SHA-256 hash is stored.

```json
{
  "mcpServers": {
    "shadesql": {
      "url": "http://host:4545/mcp",
      "headers": { "Authorization": "Bearer ${SHADESQL_MCP_TOKEN}" },
      "exposure": "deferred"
    }
  }
}
```

With pi:

```sh
export SHADESQL_MCP_TOKEN='shadesql_...'
pi mcp add shadesql --url http://host:4545/mcp --bearer-token-env-var SHADESQL_MCP_TOKEN
```

`exposure: "deferred"` (or `"codemode"`) keeps the tools searchable instead of
declaring all of them up front.

Tools: `list_databases`, `create_database`, `fork_database`, `promote_database`,
`list_snapshots`, `snapshot_database`, `delete_snapshot`, `read_schema`,
`connection_url`, `start_analytics`, `analytics_status`, `analytics_report`.

`connection_url` creates a temporary PostgreSQL login that is a member of the
database owner, valid for the requested TTL (default 60 minutes, maximum 24
hours). The login and any privileges it holds are removed when the database
restarts, and expired logins are swept periodically. Objects it created are
reassigned to the owner before the login is dropped. The returned URL uses the
normal proxy port, so it is the same URL clients use.

MCP access is admin-level: a key can create, fork, promote, snapshot and inspect databases. Keep tokens
out of source control and revoke keys you no longer use.

## Run

```sh
./build.sh                                       # shadesql:latest, host arch, Apache-2.0 TimescaleDB
./build.sh --tag 0.2.0 --platform linux/amd64
./build.sh --timescaledb community --tag 0.2.0-community  # TimescaleDB Community Edition
docker compose up -d
```

The default build installs the PGDG `+dfsg` TimescaleDB packages (Apache-2.0,
TSL code removed). `--timescaledb community` installs the official TimescaleDB
Community Edition packages from the Timescale apt repository instead; that
image includes code under the Timescale License. GitHub release builds use the
default.

`docker-compose.yml` binds `0.0.0.0:4545` (UI) and `0.0.0.0:4546` (PostgreSQL
proxy), keeps `/data` on the `shadesql-data` volume, and runs privileged so ZFS
can mount datasets.

### Storage backend

The entrypoint creates (or imports) a ZFS pool in a single file under `/data`,
sized by `SHADESQL_POOL_SIZE` (default `20G`). The file is exported as a loop
device and that device is used as the vdev: ZFS cannot open a file path that
only exists in the container's mount namespace when `/data` is a Docker named
volume. The pool stays imported across container restarts; `zfs mount -a`
remounts its datasets into the new mount namespace.

ZFS needs the kernel module on the host, `/dev/zfs` and loop devices in the
container, so the service must run with `privileged: true` (as in the compose
file). When the host has no ZFS, the entrypoint selects a directory-copy
backend instead: the same snapshot, fork, promote and delete operations, but
snapshots are full copies (`cp --reflink=auto`) instead of copy-on-write
clones. The UI shows which backend is active. The backend is chosen at startup;
existing data is not migrated between backends.

| Variable | Default | Meaning |
| --- | --- | --- |
| `SHADESQL_ADMIN_PORT` | `4545` | host port for the UI |
| `SHADESQL_PG_PORT` | `4546` | host port for the PostgreSQL proxy |
| `SHADESQL_PUBLIC_HOST` | `localhost` | host shown in generated connection URLs |
| `SHADESQL_PUBLIC_PORT` | `4546` | port shown in generated connection URLs |
| `SHADESQL_POOL_SIZE` | `20G` | size of the ZFS pool file |
| `SHADESQL_USER` / `SHADESQL_PASSWORD` | `admin` / `admin` | local login |
| `SHADESQL_SESSION_DIR` | `/data/sessions` | persisted Tomcat sessions |

The proxy port inside the container is `5432` (`SHADESQL_PROXY_PORT`).

## Development

```sh
cd frontend && npm ci && npm run build && cd ..
mvn package
SHADESQL_DATA_DIR=./data SHADESQL_STORAGE=copy java -jar target/shadesql-0.2.0.jar
```

Tests: `mvn test` (startup packet parsing and error responses; no PostgreSQL
needed). The runtime must be Linux with the PostgreSQL binaries at
`/usr/lib/postgresql/<version>/bin` - use the container for real work.

## License

ShadeSQL is released under the MIT License; see `LICENSE`. The Docker image
bundles PostgreSQL, TimescaleDB, pg_partman and other third-party software
under their own licenses - see `THIRD_PARTY_NOTICES.md`.
