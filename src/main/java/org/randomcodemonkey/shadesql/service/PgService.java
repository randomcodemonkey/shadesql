package org.randomcodemonkey.shadesql.service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.randomcodemonkey.shadesql.model.Shade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Runs one private PostgreSQL instance per shade and the SQL used to administer it. */
@Service
public class PgService {

  private static final Logger LOGGER = LoggerFactory.getLogger(PgService.class);

  private final StorageService storage;
  private final Path logs;
  private final Path run;

  public PgService(StorageService storage, @Value("${shadesql.data-dir:/data}") String dataDir) {
    this.storage = storage;
    Path root = Path.of(dataDir).toAbsolutePath().normalize();
    this.logs = root.resolve("logs");
    this.run = root.resolve("run");
  }

  public Path logFile(String name) {
    return logs.resolve(name + ".log");
  }

  public String logPath(String name) {
    return logFile(name).toString();
  }

  /** Initialises a fresh data directory: initdb, start, owner role and database. */
  public void init(Shade shade, boolean extensions) {
    storage.create(shade.name());
    storage.own(shade.name());
    Path data = storage.path(shade.name());
    Path passwordFile = null;
    try {
      Files.createDirectories(logs);
      Files.createDirectories(run);
      passwordFile = Files.createTempFile("shadesql-pw-", ".txt");
      Files.setPosixFilePermissions(passwordFile, PosixFilePermissions.fromString("rw-r--r--"));
      Files.writeString(passwordFile, shade.adminPassword() + "\n", StandardCharsets.UTF_8);

      run(
          "runuser",
          "-u",
          "postgres",
          "--",
          bin(shade.version(), "initdb"),
          "-D",
          data.toString(),
          "-U",
          "postgres",
          "--pwfile=" + passwordFile,
          "--auth-local=trust",
          "--auth-host=scram-sha-256",
          "--encoding=UTF8",
          "--no-locale");
    } catch (IOException e) {
      throw ApiException.failed("cannot initialise " + shade.name() + ": " + e.getMessage());
    } finally {
      if (passwordFile != null) {
        try {
          Files.deleteIfExists(passwordFile);
        } catch (IOException ignored) {
          // best effort
        }
      }
    }

    start(shade, false);

    String name = quoteIdent(shade.name());
    exec(
        shade,
        "postgres",
        "CREATE ROLE "
            + name
            + " LOGIN PASSWORD "
            + quoteLiteral(shade.password()));
    exec(shade, "postgres", "CREATE DATABASE " + name + " OWNER " + name);

    if (extensions) {
      tryExec(shade, "CREATE EXTENSION IF NOT EXISTS pg_stat_statements");
      tryExec(shade, "CREATE EXTENSION IF NOT EXISTS timescaledb");
      tryExec(shade, "CREATE SCHEMA IF NOT EXISTS partman");
      tryExec(shade, "CREATE EXTENSION IF NOT EXISTS pg_partman SCHEMA partman");
    }
  }

  public void start(Shade shade) {
    start(shade, true);
  }

  private void start(Shade shade, boolean cleanupTempRoles) {
    if (running(shade)) {
      return;
    }
    Path data = storage.path(shade.name());
    if (!Files.isDirectory(data)) {
      throw ApiException.failed("data directory for " + shade.name() + " is missing");
    }
    String options =
        "-p "
            + shade.port()
            + " -c listen_addresses=127.0.0.1 -c unix_socket_directories="
            + run
            + " -c shared_preload_libraries=timescaledb,pg_stat_statements"
            + " -c pg_stat_statements.track=all -c max_connections=100"
            + " -c log_min_messages=warning";
    run(
        "runuser",
        "-u",
        "postgres",
        "--",
        bin(shade.version(), "pg_ctl"),
        "-D",
        data.toString(),
        "-l",
        logFile(shade.name()).toString(),
        "-o",
        options,
        "start",
        "-w",
        "-t",
        "60");
    if (cleanupTempRoles) {
      dropTempRoles(shade, false);
    }
  }

  public void stop(Shade shade) {
    if (!Files.isDirectory(storage.path(shade.name())) || !running(shade)) {
      return;
    }
    try {
      run(
          "runuser",
          "-u",
          "postgres",
          "--",
          bin(shade.version(), "pg_ctl"),
          "-D",
          storage.path(shade.name()).toString(),
          "stop",
          "-m",
          "fast",
          "-w",
          "-t",
          "60");
    } catch (ApiException e) {
      LOGGER.warn("stopping {} failed: {}", shade.name(), e.getMessage());
    }
  }

  /**
   * Drops MCP logins. Objects a temporary login created are reassigned to the shade owner
   * and its privileges are removed before the role is dropped.
   */
  public void dropTempRoles(Shade shade, boolean expiredOnly) {
    if (!running(shade)) {
      return;
    }
    String filter =
        expiredOnly ? " and rolvaliduntil is not null and rolvaliduntil < now()" : "";
    try {
      exec(
          shade,
          shade.database(),
          """
          DO $shadesql$
          DECLARE
            r record;
            o text := """
              + quoteLiteral(shade.database())
              + """
          ;
          BEGIN
            FOR r IN SELECT rolname FROM pg_roles
              WHERE starts_with(rolname, 'shadesql_mcp_')
          """
              + filter
              + """
              LOOP
                BEGIN
                  EXECUTE format('REASSIGN OWNED BY %I TO %I', r.rolname, o);
                  EXECUTE format('DROP OWNED BY %I', r.rolname);
                  EXECUTE format('REVOKE CONNECT ON DATABASE %I FROM %I',
                                 current_database(), r.rolname);
                  EXECUTE format('DROP ROLE %I', r.rolname);
                EXCEPTION WHEN OTHERS THEN
                  RAISE WARNING 'could not drop temporary role %: %', r.rolname, SQLERRM;
                END;
              END LOOP;
          END
          $shadesql$;
          """);
    } catch (ApiException e) {
      LOGGER.warn("cannot drop temporary logins of {}: {}", shade.name(), e.getMessage());
    }
  }

  public boolean running(Shade shade) {
    try (Socket socket = new Socket()) {
      socket.connect(new InetSocketAddress("127.0.0.1", shade.port()), 400);
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  public void exec(Shade shade, String database, String sql) {
    try (Connection connection = connect(shade, database);
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    } catch (SQLException e) {
      throw ApiException.failed(shade.name() + ": " + e.getMessage());
    }
  }

  public void tryExec(Shade shade, String sql) {
    try {
      exec(shade, shade.database(), sql);
    } catch (ApiException e) {
      LOGGER.warn("{}: {} ({})", shade.name(), sql, e.getMessage());
    }
  }

  public <T> List<T> query(Shade shade, String database, String sql, RowMapper<T> mapper) {
    List<T> result = new ArrayList<>();
    try (Connection connection = connect(shade, database);
        Statement statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      while (rows.next()) {
        result.add(mapper.map(rows));
      }
      return result;
    } catch (SQLException e) {
      throw ApiException.failed(shade.name() + ": " + e.getMessage());
    }
  }

  public Connection connect(Shade shade, String database) throws SQLException {
    String url =
        "jdbc:postgresql://127.0.0.1:"
            + shade.port()
            + "/"
            + database
            // simple protocol: analytics sends EXPLAIN (GENERIC_PLAN) with $1 placeholders
            // literally, and the extended protocol would try to bind them in the driver.
            + "?sslmode=disable&connectTimeout=5&socketTimeout=60&preferQueryMode=simple";
    return DriverManager.getConnection(url, "postgres", shade.adminPassword());
  }

  /** Reads the remote server version and rejects sources this image cannot host. */
  public int remoteMajor(Remote remote) {
    String url =
        "jdbc:postgresql://"
            + remote.host()
            + ":"
            + remote.port()
            + "/"
            + remote.database()
            + "?sslmode=prefer&connectTimeout=10&socketTimeout=60";
    try (Connection connection =
            DriverManager.getConnection(url, remote.username(), remote.password());
        Statement statement = connection.createStatement();
        ResultSet rows =
            statement.executeQuery("select current_setting('server_version_num')")) {
      rows.next();
      return rows.getInt(1) / 10000;
    } catch (SQLException e) {
      throw ApiException.failed(
          "cannot connect to " + remote.host() + ":" + remote.port() + "/" + remote.database()
              + ": " + e.getMessage());
    }
  }

  /** Copies schema and data from the remote database into an empty local one. */
  public void copyFrom(Shade target, Remote remote) {
    Path directory = logs.getParent().resolve("imports");
    Path dump = null;
    try {
      Files.createDirectories(directory);
      dump = Files.createTempFile(directory, "import-", ".dump");

      run(
          Map.of(
              "PGPASSWORD", remote.password(),
              "PGSSLMODE", "prefer",
              "PGCONNECT_TIMEOUT", "10"),
          7200,
          bin(target.version(), "pg_dump"),
          "--format=custom",
          "--no-owner",
          "--no-privileges",
          "--host",
          remote.host(),
          "--port",
          Integer.toString(remote.port()),
          "--username",
          remote.username(),
          "--dbname",
          remote.database(),
          "--no-password",
          "--file",
          dump.toString());

      run(
          Map.of(
              "PGPASSWORD", target.adminPassword(),
              "PGSSLMODE", "disable",
              "PGCONNECT_TIMEOUT", "10"),
          7200,
          bin(target.version(), "pg_restore"),
          "--format=custom",
          "--no-owner",
          "--no-privileges",
          "--host",
          "127.0.0.1",
          "--port",
          Integer.toString(target.port()),
          "--username",
          "postgres",
          "--dbname",
          target.database(),
          "--no-password",
          dump.toString());

      exec(
          target,
          target.database(),
          OWNERSHIP_SQL.replace("__OWNER__", quoteLiteral(target.database())));
      tryExec(target, "CREATE EXTENSION IF NOT EXISTS pg_stat_statements");
      exec(target, target.database(), "ANALYZE");
    } catch (IOException e) {
      throw ApiException.failed("cannot prepare import: " + e.getMessage());
    } finally {
      if (dump != null) {
        try {
          Files.deleteIfExists(dump);
        } catch (IOException ignored) {
          // best effort
        }
      }
    }
  }

  /** A remote database to dump from. */
  public record Remote(
      String host, int port, String database, String username, String password) {}

  private static final String OWNERSHIP_SQL =
      """
      DO $shadesql$
      DECLARE
        o text := __OWNER__;
        r record;
      BEGIN
        FOR r IN
          SELECT n.nspname
          FROM pg_namespace n
          WHERE n.nspname NOT IN ('pg_catalog', 'information_schema')
            AND n.nspname NOT LIKE 'pg_temp%'
            AND n.nspname NOT LIKE 'pg_toast%'
            AND n.nspowner = 'postgres'::regrole
            AND NOT EXISTS (SELECT 1 FROM pg_depend d
                            WHERE d.classid = 'pg_namespace'::regclass
                              AND d.objid = n.oid AND d.deptype = 'e')
        LOOP
          EXECUTE format('ALTER SCHEMA %I OWNER TO %I', r.nspname, o);
        END LOOP;

        FOR r IN
          SELECT n.nspname, c.relname, c.relkind
          FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
          WHERE c.relowner = 'postgres'::regrole
            AND n.nspname NOT IN ('pg_catalog', 'information_schema')
            AND n.nspname NOT LIKE 'pg_temp%'
            AND n.nspname NOT LIKE 'pg_toast%'
            AND c.relkind IN ('r', 'p', 'S', 'v', 'm', 'f')
            AND NOT EXISTS (SELECT 1 FROM pg_depend d
                            WHERE d.classid = 'pg_class'::regclass
                              AND d.objid = c.oid AND d.deptype = 'e')
            -- serial-owned sequences follow their table's owner
            AND (c.relkind <> 'S' OR NOT EXISTS (
                  SELECT 1 FROM pg_depend d2
                  WHERE d2.classid = 'pg_class'::regclass AND d2.objid = c.oid
                    AND d2.refclassid = 'pg_class'::regclass
                    AND d2.deptype IN ('a', 'i')))
        LOOP
          IF r.relkind IN ('r', 'p') THEN
            EXECUTE format('ALTER TABLE %I.%I OWNER TO %I', r.nspname, r.relname, o);
          ELSIF r.relkind = 'S' THEN
            EXECUTE format('ALTER SEQUENCE %I.%I OWNER TO %I', r.nspname, r.relname, o);
          ELSIF r.relkind = 'v' THEN
            EXECUTE format('ALTER VIEW %I.%I OWNER TO %I', r.nspname, r.relname, o);
          ELSIF r.relkind = 'm' THEN
            EXECUTE format('ALTER MATERIALIZED VIEW %I.%I OWNER TO %I', r.nspname, r.relname, o);
          ELSIF r.relkind = 'f' THEN
            EXECUTE format('ALTER FOREIGN TABLE %I.%I OWNER TO %I', r.nspname, r.relname, o);
          END IF;
        END LOOP;

        FOR r IN
          SELECT n.nspname, t.typname
          FROM pg_type t JOIN pg_namespace n ON n.oid = t.typnamespace
          WHERE t.typowner = 'postgres'::regrole
            AND t.typtype IN ('d', 'e', 'r', 'm')
            AND n.nspname NOT IN ('pg_catalog', 'information_schema')
            AND n.nspname NOT LIKE 'pg_temp%'
            AND NOT EXISTS (SELECT 1 FROM pg_depend d
                            WHERE d.classid = 'pg_type'::regclass
                              AND d.objid = t.oid AND d.deptype = 'e')
        LOOP
          EXECUTE format('ALTER TYPE %I.%I OWNER TO %I', r.nspname, r.typname, o);
        END LOOP;

        FOR r IN
          SELECT n.nspname, p.proname, p.prokind,
                 pg_get_function_identity_arguments(p.oid) AS args
          FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
          WHERE p.proowner = 'postgres'::regrole
            AND n.nspname NOT IN ('pg_catalog', 'information_schema')
            AND n.nspname NOT LIKE 'pg_temp%'
            AND p.prokind IN ('f', 'p')
            AND NOT EXISTS (SELECT 1 FROM pg_depend d
                            WHERE d.classid = 'pg_proc'::regclass
                              AND d.objid = p.oid AND d.deptype = 'e')
        LOOP
          IF r.prokind = 'p' THEN
            EXECUTE format('ALTER PROCEDURE %I.%I(%s) OWNER TO %I',
                           r.nspname, r.proname, r.args, o);
          ELSE
            EXECUTE format('ALTER FUNCTION %I.%I(%s) OWNER TO %I',
                           r.nspname, r.proname, r.args, o);
          END IF;
        END LOOP;
      END
      $shadesql$;
      """;

  public static String quoteIdent(String value) {
    return '"' + value.replace("\"", "\"\"") + '"';
  }

  public static String quoteLiteral(String value) {
    return '\'' + value.replace("'", "''") + '\'';
  }

  public static String bin(int version, String tool) {
    return "/usr/lib/postgresql/" + version + "/bin/" + tool;
  }

  private String run(String... command) {
    return run(Map.of(), 180, command);
  }

  private String run(Map<String, String> environment, long timeoutSeconds, String... command) {
    Process process = null;
    try {
      ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
      builder.environment().putAll(environment);
      process = builder.start();
      byte[] output = process.getInputStream().readAllBytes();
      if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
        process.destroyForcibly();
        throw ApiException.failed("timed out: " + String.join(" ", command));
      }
      String text = new String(output, StandardCharsets.UTF_8).trim();
      if (process.exitValue() != 0) {
        throw ApiException.failed(
            text.isBlank() ? String.join(" ", command) + " failed" : text);
      }
      return text;
    } catch (IOException e) {
      throw ApiException.failed("cannot run " + command[0] + ": " + e.getMessage());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw ApiException.failed("interrupted: " + String.join(" ", command));
    } finally {
      if (process != null && process.isAlive()) {
        process.destroyForcibly();
      }
    }
  }

  /** Maps one JDBC row. */
  @FunctionalInterface
  public interface RowMapper<T> {
    T map(ResultSet row) throws SQLException;
  }
}
