package org.randomcodemonkey.shadesql.service;

import jakarta.annotation.PreDestroy;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;
import org.randomcodemonkey.shadesql.model.Shade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/** Database lifecycle: create, snapshot, fork, promote, start, stop, users and schema view. */
@Service
public class ShadeService {

  private static final Logger LOGGER = LoggerFactory.getLogger(ShadeService.class);
  private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,40}");
  private static final Pattern USER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,62}");
  private static final List<Integer> VERSIONS = List.of(16, 17, 18);
  private static final SecureRandom RANDOM = new SecureRandom();

  private final StateStore store;
  private final StorageService storage;
  private final PgService pg;
  private final String publicHost;
  private final int publicPort;

  public ShadeService(
      StateStore store,
      StorageService storage,
      PgService pg,
      @Value("${shadesql.public-host:localhost}") String publicHost,
      @Value("${shadesql.public-port:4546}") int publicPort) {
    this.store = store;
    this.storage = storage;
    this.pg = pg;
    this.publicHost = publicHost;
    this.publicPort = publicPort;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void boot() {
    for (Shade shade : list()) {
      if (!shade.running()) {
        continue;
      }
      try {
        pg.start(shade);
      } catch (RuntimeException e) {
        LOGGER.warn("could not start {}: {}", shade.name(), e.getMessage());
      }
    }
    LOGGER.info(
        "ShadeSQL ready: {} databases, storage backend {}",
        list().size(),
        storage.backend());
  }

  @PreDestroy
  public void shutdown() {
    for (Shade shade : list()) {
      pg.stop(shade);
    }
  }

  public List<Shade> list() {
    return store.read(state -> List.copyOf(state.shades));
  }

  public Shade get(String name) {
    return store
        .read(state -> state.shades.stream().filter(s -> s.name().equals(name)).findFirst())
        .orElseThrow(() -> ApiException.notFound("no database named " + name));
  }

  public Shade route(String name) {
    return list().stream().filter(s -> s.name().equals(name)).findFirst().orElse(null);
  }

  public List<ShadeView> views() {
    return list().stream().map(this::view).toList();
  }

  public ShadeView view(Shade shade) {
    boolean running = pg.running(shade);
    long active = 0;
    if (running) {
      try {
        active =
            pg.query(
                    shade,
                    shade.database(),
                    "select count(*) from pg_stat_activity "
                        + "where datname = current_database() "
                        + "and state = 'active' and pid <> pg_backend_pid()",
                    row -> row.getLong(1))
                .get(0);
      } catch (RuntimeException e) {
        LOGGER.debug("cannot count connections of {}: {}", shade.name(), e.getMessage());
      }
    }
    return new ShadeView(
        shade.name(),
        shade.version(),
        running ? "running" : "stopped",
        storage.backend(),
        shade.database(),
        shade.password(),
        url(shade),
        shade.createdAt(),
        shade.forkOf(),
        storage.size(shade.name()),
        active);
  }

  public synchronized ShadeView create(String name, int version) {
    validateName(name);
    if (!VERSIONS.contains(version)) {
      throw ApiException.badRequest("version must be one of " + VERSIONS);
    }
    if (route(name) != null) {
      throw ApiException.conflict("database " + name + " already exists");
    }

    Shade shade =
        new Shade(
            name,
            version,
            nextPort(),
            name,
            password(),
            password(),
            Instant.now().toString(),
            null,
            true);
    ShadeView created = provision(shade, true, () -> {});
    LOGGER.info("created {} (pg{}) on port {}", name, version, shade.port());
    return created;
  }

  /** Creates a local shade from a remote database: same major version, schema and data. */
  public synchronized ShadeView importDatabase(ImportRequest request) {
    validateName(request.name());
    if (route(request.name()) != null) {
      throw ApiException.conflict("database " + request.name() + " already exists");
    }
    String host = required(request.host(), "host");
    String database = required(request.database(), "database");
    String username = required(request.username(), "username");
    int port = request.port() == null ? 5432 : request.port();
    if (port < 1 || port > 65535) {
      throw ApiException.badRequest("invalid remote port: " + port);
    }

    PgService.Remote remote =
        new PgService.Remote(
            host, port, database, username, request.password() == null ? "" : request.password());
    int version = pg.remoteMajor(remote);
    if (!VERSIONS.contains(version)) {
      throw ApiException.badRequest(
          "remote PostgreSQL " + version + " is not supported; ShadeSQL runs "
              + VERSIONS + " only");
    }

    Shade shade =
        new Shade(
            request.name(),
            version,
            nextPort(),
            request.name(),
            password(),
            password(),
            Instant.now().toString(),
            null,
            true);
    ShadeView imported = provision(shade, false, () -> pg.copyFrom(shade, remote));
    LOGGER.info(
        "imported {} (pg{}) from {}:{}/{}", shade.name(), version, host, port, database);
    return imported;
  }

  /** Initialises a shade, optionally runs extra work, then records it. Cleans up on failure. */
  private ShadeView provision(Shade shade, boolean extensions, Runnable work) {
    try {
      pg.init(shade, extensions);
      work.run();
    } catch (RuntimeException e) {
      LOGGER.warn("provisioning {} failed: {}", shade.name(), e.getMessage());
      pg.stop(shade);
      destroyQuietly(shade.name());
      throw e;
    }
    store.mutate(state -> state.shades.add(shade));
    return view(shade);
  }

  private static String required(String value, String name) {
    if (value == null || value.isBlank()) {
      throw ApiException.badRequest("remote " + name + " is required");
    }
    return value.trim();
  }

  public synchronized void remove(String name) {
    Shade shade = get(name);
    if (list().stream().anyMatch(other -> name.equals(other.forkOf()))) {
      throw ApiException.conflict("delete the forks of " + name + " first");
    }
    halt(shade);
    storage.destroy(name);
    store.mutate(state -> state.shades.removeIf(s -> s.name().equals(name)));
    LOGGER.info("removed {}", name);
  }

  public synchronized ShadeView start(String name) {
    Shade shade = get(name);
    pg.start(shade);
    setRunning(name, true);
    return view(get(name));
  }

  public synchronized ShadeView stop(String name) {
    Shade shade = get(name);
    pg.stop(shade);
    setRunning(name, false);
    return view(get(name));
  }

  public List<StorageService.Snapshot> snapshots(String name) {
    Shade shade = get(name);
    return storage.snapshots(shade.name());
  }

  public synchronized StorageService.Snapshot createSnapshot(String name, String label) {
    Shade shade = get(name);
    boolean wasRunning = halt(shade);
    try {
      String snap = storage.snapshot(name, label);
      return new StorageService.Snapshot(snap, System.currentTimeMillis());
    } finally {
      resume(shade, wasRunning);
    }
  }

  public synchronized void deleteSnapshot(String name, String snapshot) {
    get(name);
    storage.destroySnapshot(name, snapshot);
  }

  public synchronized ShadeView fork(String sourceName, String newName, String snapshot) {
    validateName(newName);
    Shade source = get(sourceName);
    if (route(newName) != null) {
      throw ApiException.conflict("database " + newName + " already exists");
    }

    boolean wasRunning = halt(source);
    Shade fork =
        new Shade(
            newName,
            source.version(),
            nextPort(),
            source.database(),
            source.password(),
            source.adminPassword(),
            Instant.now().toString(),
            source.name(),
            true);
    try {
      storage.fork(source.name(), snapshot, newName);
      storage.own(newName);
      store.mutate(state -> state.shades.add(fork));
      pg.start(fork);
    } catch (RuntimeException e) {
      pg.stop(fork);
      store.mutate(state -> state.shades.removeIf(s -> s.name().equals(newName)));
      destroyQuietly(newName);
      throw e;
    } finally {
      resume(source, wasRunning);
    }
    LOGGER.info("forked {} from {}", newName, sourceName);
    return view(fork);
  }

  public synchronized ShadeView promote(String forkName) {
    Shade fork = get(forkName);
    if (fork.forkOf() == null) {
      throw ApiException.badRequest(forkName + " is not a fork");
    }
    Shade master = get(fork.forkOf());
    halt(fork);
    halt(master);
    storage.promote(fork.name(), master.name());
    store.mutate(
        state -> {
          state.shades.removeIf(s -> s.name().equals(forkName));
          for (int i = 0; i < state.shades.size(); i++) {
            if (state.shades.get(i).name().equals(master.name())) {
              state.shades.set(i, master.withRunning(true));
            }
          }
        });
    Shade promoted = get(master.name());
    pg.start(promoted);
    LOGGER.info("promoted {} into {}", forkName, master.name());
    return view(promoted);
  }

  public SchemaInfo schema(String name) {
    Shade shade = get(name);
    if (!pg.running(shade)) {
      throw ApiException.conflict(name + " is not running");
    }
    List<TableInfo> tables =
        pg.query(
            shade,
            shade.database(),
            """
            select n.nspname, c.relname,
                   greatest(c.reltuples, coalesce(s.n_live_tup, 0), 0)::bigint as est_rows,
                   pg_total_relation_size(c.oid), pg_relation_size(c.oid), pg_indexes_size(c.oid)
            from pg_class c
            join pg_namespace n on n.oid = c.relnamespace
            left join pg_stat_user_tables s on s.relid = c.oid
            where c.relkind in ('r', 'p')
              and n.nspname not in ('pg_catalog', 'information_schema')
            order by pg_total_relation_size(c.oid) desc
            """,
            row ->
                new TableInfo(
                    row.getString(1),
                    row.getString(2),
                    row.getLong(3),
                    row.getLong(4),
                    row.getLong(5),
                    row.getLong(6)));
    List<IndexInfo> indexes =
        pg.query(
            shade,
            shade.database(),
            """
            select n.nspname, t.relname, ic.relname,
                   pg_relation_size(i.indexrelid), i.indisunique, i.indisprimary,
                   pg_get_indexdef(i.indexrelid)
            from pg_index i
            join pg_class ic on ic.oid = i.indexrelid
            join pg_class t on t.oid = i.indrelid
            join pg_namespace n on n.oid = t.relnamespace
            where n.nspname not in ('pg_catalog', 'information_schema')
            order by pg_relation_size(i.indexrelid) desc
            """,
            row ->
                new IndexInfo(
                    row.getString(1),
                    row.getString(2),
                    row.getString(3),
                    row.getLong(4),
                    row.getBoolean(5),
                    row.getBoolean(6),
                    row.getString(7)));
    List<ForeignKeyInfo> foreignKeys =
        pg.query(
            shade,
            shade.database(),
            """
            select con.conname, n.nspname || '.' || c.relname,
                   fn.nspname || '.' || fc.relname, pg_get_constraintdef(con.oid)
            from pg_constraint con
            join pg_class c on c.oid = con.conrelid
            join pg_namespace n on n.oid = c.relnamespace
            join pg_class fc on fc.oid = con.confrelid
            join pg_namespace fn on fn.oid = fc.relnamespace
            where con.contype = 'f'
            order by 2
            """,
            row ->
                new ForeignKeyInfo(
                    row.getString(1), row.getString(2), row.getString(3), row.getString(4)));
    return new SchemaInfo(tables, indexes, foreignKeys);
  }

  public List<UserView> users(String name) {
    Shade shade = get(name);
    return pg.query(
        shade,
        "postgres",
        "select rolname, rolsuper, rolcanlogin from pg_roles "
            + "where rolcanlogin and rolname not like 'pg\\_%' order by rolname",
        row -> new UserView(row.getString(1), row.getBoolean(2), row.getBoolean(3)));
  }

  public synchronized CreatedUser createUser(String name, String username, String newPassword) {
    Shade shade = get(name);
    if (!USER.matcher(username).matches()) {
      throw ApiException.badRequest("invalid user name: " + username);
    }
    String secret = newPassword == null || newPassword.isBlank() ? password() : newPassword;
    pg.exec(
        shade,
        "postgres",
        "CREATE ROLE "
            + PgService.quoteIdent(username)
            + " LOGIN PASSWORD "
            + PgService.quoteLiteral(secret));
    return new CreatedUser(username, secret);
  }

  public synchronized void setPassword(String name, String username, String newPassword) {
    Shade shade = get(name);
    if ("postgres".equals(username)) {
      throw ApiException.conflict("the postgres superuser is managed by ShadeSQL");
    }
    if (newPassword == null || newPassword.isBlank()) {
      throw ApiException.badRequest("password is required");
    }
    pg.exec(
        shade,
        "postgres",
        "ALTER ROLE "
            + PgService.quoteIdent(username)
            + " WITH PASSWORD "
            + PgService.quoteLiteral(newPassword));
    if (username.equals(shade.database())) {
      store.mutate(
          state -> {
            for (int i = 0; i < state.shades.size(); i++) {
              Shade current = state.shades.get(i);
              if (current.name().equals(name)) {
                state.shades.set(
                    i,
                    new Shade(
                        current.name(),
                        current.version(),
                        current.port(),
                        current.database(),
                        newPassword,
                        current.adminPassword(),
                        current.createdAt(),
                        current.forkOf(),
                        current.running()));
              }
            }
          });
    }
  }

  public synchronized void deleteUser(String name, String username) {
    Shade shade = get(name);
    if (username.equals(shade.database()) || "postgres".equals(username)) {
      throw ApiException.conflict("cannot drop the database owner or postgres");
    }
    pg.exec(shade, "postgres", "DROP ROLE " + PgService.quoteIdent(username));
  }

  private boolean halt(Shade shade) {
    boolean wasRunning = pg.running(shade);
    if (wasRunning) {
      pg.stop(shade);
    }
    return wasRunning;
  }

  private void resume(Shade shade, boolean wasRunning) {
    if (!wasRunning) {
      return;
    }
    try {
      pg.start(shade);
    } catch (RuntimeException e) {
      LOGGER.warn("could not restart {}: {}", shade.name(), e.getMessage());
    }
  }

  private void setRunning(String name, boolean running) {
    store.mutate(
        state -> {
          for (int i = 0; i < state.shades.size(); i++) {
            Shade shade = state.shades.get(i);
            if (shade.name().equals(name)) {
              state.shades.set(i, shade.withRunning(running));
            }
          }
        });
  }

  private void destroyQuietly(String name) {
    try {
      storage.destroy(name);
    } catch (RuntimeException e) {
      LOGGER.warn("could not remove data of {}: {}", name, e.getMessage());
    }
  }

  private int nextPort() {
    List<Integer> used = new ArrayList<>();
    store.read(state -> {
      state.shades.forEach(shade -> used.add(shade.port()));
      return null;
    });
    for (int port = 5501; port < 6500; port++) {
      if (!used.contains(port)) {
        return port;
      }
    }
    throw ApiException.conflict("no free postgres port");
  }

  private static void validateName(String name) {
    if (name == null || !NAME.matcher(name).matches()) {
      throw ApiException.badRequest(
          "invalid name: use 1-41 characters, a-z, 0-9 and _ starting with a letter");
    }
  }

  private static String password() {
    byte[] bytes = new byte[24];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private String url(Shade shade) {
    return "postgresql://"
        + shade.database()
        + ":"
        + shade.password()
        + "@"
        + publicHost
        + ":"
        + publicPort
        + "/"
        + shade.name();
  }

  /** Database summary for the UI. */
  public record ShadeView(
      String name,
      int version,
      String status,
      String backend,
      String username,
      String password,
      String url,
      String createdAt,
      String forkOf,
      long bytes,
      long activeConnections) {}

  /** Tables, indexes and foreign keys of one database. */
  public record SchemaInfo(
      List<TableInfo> tables, List<IndexInfo> indexes, List<ForeignKeyInfo> foreignKeys) {}

  public record TableInfo(
      String schema,
      String table,
      long rows,
      long totalBytes,
      long heapBytes,
      long indexBytes) {}

  public record IndexInfo(
      String schema,
      String table,
      String name,
      long bytes,
      boolean unique,
      boolean primary,
      String definition) {}

  public record ForeignKeyInfo(String name, String table, String referencedTable, String definition) {}

  public record UserView(String name, boolean superuser, boolean canLogin) {}

  public record CreatedUser(String name, String password) {}

  /** Remote source for an import. */
  public record ImportRequest(
      String name,
      String host,
      Integer port,
      String database,
      String username,
      String password) {}
}
