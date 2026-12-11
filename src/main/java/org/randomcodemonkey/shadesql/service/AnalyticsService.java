package org.randomcodemonkey.shadesql.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.randomcodemonkey.shadesql.model.Shade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/**
 * Analytics mode: takes a baseline of {@code pg_stat_statements} and table/index counters, waits
 * for the requested duration and turns the difference into a report. Nothing is reset, so
 * concurrent analytics windows never disturb each other's data.
 */
@Service
public class AnalyticsService {

  private static final Logger LOGGER = LoggerFactory.getLogger(AnalyticsService.class);
  private static final Pattern EXPLAINABLE =
      Pattern.compile("(?is)^\\s*(select|with|insert|update|delete|merge|values|table)\\b");

  private final ShadeService shades;
  private final PgService pg;
  private final ObjectMapper mapper;
  private final Path directory;

  private Session session;

  public AnalyticsService(
      ShadeService shades,
      PgService pg,
      @Qualifier("jsonObjectMapper") ObjectMapper mapper,
      @Value("${shadesql.data-dir:/data}") String dataDir) {
    this.shades = shades;
    this.pg = pg;
    this.mapper = mapper.rebuild().enable(SerializationFeature.INDENT_OUTPUT).build();
    this.directory = Path.of(dataDir).toAbsolutePath().normalize().resolve("analytics");
  }

  public synchronized Status start(int minutes) {
    if (session != null) {
      throw ApiException.conflict("analytics is already running");
    }
    int length = minutes <= 0 ? 5 : Math.min(minutes, 120);
    long now = System.currentTimeMillis();
    session = new Session(now, now + length * 60_000L, length, collectBaseline());
    Session current = session;
    Thread.ofVirtual()
        .name("shadesql-analytics")
        .start(
            () -> {
              try {
                Thread.sleep(Math.max(0, current.endsAt - System.currentTimeMillis()));
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
              }
              finish(current);
            });
    LOGGER.info("analytics started for {} minutes across {} databases",
        length, session.baseline.size());
    return status();
  }

  public synchronized Status stop() {
    if (session != null) {
      finish(session);
    }
    return status();
  }

  public synchronized Status status() {
    List<ReportSummary> reports = reportSummaries();
    if (session == null) {
      return new Status(false, null, null, 0, 0, shades.views().size(), reports);
    }
    long remaining = Math.max(0, (session.endsAt - System.currentTimeMillis()) / 1000);
    return new Status(
        true,
        Instant.ofEpochMilli(session.startedAt).toString(),
        Instant.ofEpochMilli(session.endsAt).toString(),
        session.minutes,
        remaining,
        session.baseline.size(),
        reports);
  }

  public List<ReportSummary> reportSummaries() {
    List<ReportSummary> result = new ArrayList<>();
    if (!Files.isDirectory(directory)) {
      return result;
    }
    try (Stream<Path> files = Files.list(directory)) {
      files
          .filter(path -> path.getFileName().toString().endsWith(".json"))
          .forEach(
              path -> {
                try {
                  AnalyticsReport report =
                      mapper.readValue(Files.readString(path), AnalyticsReport.class);
                  result.add(
                      new ReportSummary(
                          report.id(),
                          report.startedAt(),
                          report.endedAt(),
                          report.minutes(),
                          report.databases().size(),
                          report.databases().stream().mapToDouble(DatabaseReport::totalMs).sum()));
                } catch (RuntimeException | IOException e) {
                  LOGGER.warn("cannot read report {}: {}", path, e.getMessage());
                }
              });
    } catch (IOException e) {
      throw new UncheckedIOException("cannot list reports", e);
    }
    result.sort(Comparator.comparing(ReportSummary::startedAt).reversed());
    return result;
  }

  public AnalyticsReport report(String id) {
    Path file = reportPath(id);
    if (!Files.isRegularFile(file)) {
      throw ApiException.notFound("no report " + id);
    }
    try {
      return mapper.readValue(Files.readString(file), AnalyticsReport.class);
    } catch (IOException e) {
      throw ApiException.failed("cannot read report " + id + ": " + e.getMessage());
    }
  }

  public synchronized void deleteReport(String id) {
    Path file = reportPath(id);
    if (!Files.isRegularFile(file)) {
      throw ApiException.notFound("no report " + id);
    }
    try {
      Files.delete(file);
    } catch (IOException e) {
      throw ApiException.failed("cannot delete report " + id + ": " + e.getMessage());
    }
  }

  private Path reportPath(String id) {
    return directory.resolve(id.replaceAll("[^0-9]", "") + ".json");
  }

  private synchronized void finish(Session running) {
    if (session == null || session != running) {
      return;
    }
    session = null;
    AnalyticsReport report = build(running);
    try {
      Files.createDirectories(directory);
      Files.writeString(
          directory.resolve(report.id() + ".json"), mapper.writeValueAsString(report));
      LOGGER.info("analytics report {} written", report.id());
    } catch (IOException e) {
      throw new UncheckedIOException("cannot write analytics report", e);
    }
  }

  private Map<String, DatabaseBaseline> collectBaseline() {
    Map<String, DatabaseBaseline> baseline = new LinkedHashMap<>();
    for (Shade shade : shades.list()) {
      if (!pg.running(shade)) {
        continue;
      }
      try {
        baseline.put(shade.name(), collect(shade));
      } catch (RuntimeException e) {
        LOGGER.warn("analytics skipped {}: {}", shade.name(), e.getMessage());
      }
    }
    return baseline;
  }

  private DatabaseBaseline collect(Shade shade) {
    Map<String, QueryCounter> queries = new HashMap<>();
    for (QueryCounter row :
        pg.query(
            shade,
            shade.database(),
            """
            select coalesce(queryid, 0), query, calls, total_exec_time, max_exec_time
            from pg_stat_statements
            where query not like '%pg_stat_statements%'
              and query not like '%pg_stat_user_tables%'
              and query not like '%pg_stat_user_indexes%'
              and query not like '%pg_stat_activity%'
              and query not ilike 'set %'
              and query not ilike 'explain %'
            """,
            r ->
                new QueryCounter(
                    key(r.getLong(1), r.getString(2)),
                    r.getString(2),
                    r.getLong(3),
                    r.getDouble(4),
                    r.getDouble(5)))) {
      queries.put(row.key, row);
    }

    Map<String, TableCounter> tables = new HashMap<>();
    for (TableCounter row :
        pg.query(
            shade,
            shade.database(),
            """
            select n.nspname || '.' || c.relname,
                   greatest(c.reltuples, coalesce(s.n_live_tup, 0), 0)::bigint,
                   coalesce(s.seq_scan, 0), coalesce(s.idx_scan, 0)
            from pg_class c
            join pg_namespace n on n.oid = c.relnamespace
            left join pg_stat_user_tables s on s.relid = c.oid
            where c.relkind in ('r', 'p')
              and n.nspname not in ('pg_catalog', 'information_schema')
            """,
            r -> new TableCounter(r.getString(1), r.getLong(2), r.getLong(3), r.getLong(4)))) {
      tables.put(row.table, row);
    }

    Map<String, Long> indexes = new HashMap<>();
    for (Map.Entry<String, Long> row :
        pg.query(
            shade,
            shade.database(),
            """
            select schemaname || '.' || relname || '.' || indexrelname, coalesce(idx_scan, 0)
            from pg_stat_user_indexes
            """,
            r -> Map.entry(r.getString(1), r.getLong(2)))) {
      indexes.put(row.getKey(), row.getValue());
    }

    return new DatabaseBaseline(queries, tables, indexes);
  }

  private AnalyticsReport build(Session running) {
    List<DatabaseReport> databases = new ArrayList<>();
    long reportStart = running.startedAt;
    for (Map.Entry<String, DatabaseBaseline> entry : running.baseline.entrySet()) {
      Shade shade = shades.route(entry.getKey());
      if (shade == null || !pg.running(shade)) {
        continue;
      }
      try {
        DatabaseBaseline before = entry.getValue();
        DatabaseBaseline after = collect(shade);
        databases.add(difference(shade, before, after));
      } catch (RuntimeException e) {
        LOGGER.warn("analytics failed for {}: {}", shade.name(), e.getMessage());
      }
    }
    long end = System.currentTimeMillis();
    return new AnalyticsReport(
        String.valueOf(reportStart),
        Instant.ofEpochMilli(reportStart).toString(),
        Instant.ofEpochMilli(end).toString(),
        running.minutes,
        databases);
  }

  private DatabaseReport difference(
      Shade shade, DatabaseBaseline before, DatabaseBaseline after) {
    List<QueryStat> queries = new ArrayList<>();
    long calls = 0;
    double total = 0;
    for (QueryCounter now : after.queries.values()) {
      QueryCounter was = before.queries.get(now.key);
      long deltaCalls = now.calls - (was == null ? 0 : was.calls);
      if (deltaCalls <= 0) {
        continue;
      }
      double deltaTotal = now.totalMs - (was == null ? 0 : was.totalMs);
      calls += deltaCalls;
      total += deltaTotal;
      queries.add(
          new QueryStat(
              now.query,
              deltaCalls,
              round(deltaTotal),
              round(deltaTotal / deltaCalls),
              round(now.maxMs)));
    }
    queries.sort(Comparator.comparingDouble(QueryStat::totalMs).reversed());
    if (queries.size() > 50) {
      queries = new ArrayList<>(queries.subList(0, 50));
    }

    List<TableStat> tables = new ArrayList<>();
    List<String> missingIndexes = new ArrayList<>();
    List<String> unusedIndexes = new ArrayList<>();
    for (TableCounter now : after.tables.values()) {
      TableCounter was = before.tables.get(now.table);
      long seq = now.seqScans - (was == null ? 0 : was.seqScans);
      long idx = now.idxScans - (was == null ? 0 : was.idxScans);
      if (seq <= 0) {
        continue;
      }
      tables.add(new TableStat(now.table, now.rows, seq, idx));
      if (seq >= 100 && idx == 0) {
        missingIndexes.add(
            now.table
                + ": "
                + seq
                + " sequential scans, 0 index scans, ~"
                + now.rows
                + " rows");
      } else if (idx > 0 && seq > idx * 10 && now.rows > 10000) {
        missingIndexes.add(
            now.table + ": " + seq + " sequential vs " + idx + " index scans");
      }
    }
    tables.sort(Comparator.comparingLong(TableStat::seqScans).reversed());

    Set<String> unused = new HashSet<>();
    for (Map.Entry<String, Long> entry : after.indexes.entrySet()) {
      long was = before.indexes.getOrDefault(entry.getKey(), 0L);
      if (entry.getValue() - was <= 0) {
        unused.add(entry.getKey());
      }
    }
    // Only report an unused index when the table around it saw activity.
    Set<String> activeTables = new HashSet<>();
    tables.forEach(table -> activeTables.add(table.table()));
    unused.stream()
        .filter(index -> activeTables.stream().anyMatch(table -> index.startsWith(table + ".")))
        .forEach(unusedIndexes::add);

    List<UnindexedQuery> unindexedQueries = explainQueries(shade, queries);

    return new DatabaseReport(
        shade.name(),
        shade.version(),
        calls,
        round(total),
        calls == 0 ? 0 : round(total / calls),
        queries,
        tables,
        missingIndexes,
        unusedIndexes,
        unindexedQueries);
  }

  /**
   * Plans the top statements with EXPLAIN (GENERIC_PLAN) and reports the ones that sequentially
   * scan a relation without any index scan on that same relation. Planning only: nothing executes.
   */
  private List<UnindexedQuery> explainQueries(Shade shade, List<QueryStat> queries) {
    List<UnindexedQuery> result = new ArrayList<>();
    try (Connection connection = pg.connect(shade, shade.database())) {
      for (QueryStat stat : queries) {
        if (!EXPLAINABLE.matcher(stat.query()).find()) {
          continue;
        }
        String sql = "EXPLAIN (GENERIC_PLAN, FORMAT JSON) " + stat.query().strip().replaceAll(";\\s*$", "");
        try (Statement statement = connection.createStatement();
            ResultSet rows = statement.executeQuery(sql)) {
          if (!rows.next()) {
            continue;
          }
          JsonNode root = mapper.readTree(rows.getString(1));
          if (!root.isArray() || root.isEmpty()) {
            continue;
          }
          Map<String, Boolean> sequential = new HashMap<>();
          Map<String, Boolean> indexed = new HashMap<>();
          walkPlan(root.get(0).path("Plan"), sequential, indexed);
          for (String relation : sequential.keySet()) {
            if (!indexed.containsKey(relation)) {
              result.add(
                  new UnindexedQuery(
                      stat.query(),
                      relation,
                      stat.calls(),
                      stat.totalMs(),
                      stat.meanMs(),
                      stat.maxMs()));
            }
          }
        } catch (SQLException | RuntimeException e) {
          LOGGER.debug("cannot explain {} on {}: {}", stat.query(), shade.name(), e.getMessage());
        }
      }
    } catch (SQLException e) {
      LOGGER.warn("cannot plan queries on {}: {}", shade.name(), e.getMessage());
    }
    result.sort(Comparator.comparingDouble(UnindexedQuery::totalMs).reversed());
    return result;
  }

  private static void walkPlan(
      JsonNode node, Map<String, Boolean> sequential, Map<String, Boolean> indexed) {
    if (node == null || node.isMissingNode() || !node.isObject()) {
      return;
    }
    String type = node.path("Node Type").asString("");
    String relation = node.path("Relation Name").asString("");
    if (!relation.isEmpty()) {
      String schema = node.path("Schema").asString("");
      String name = schema.isEmpty() ? relation : schema + "." + relation;
      if ("Seq Scan".equals(type)) {
        sequential.put(name, Boolean.TRUE);
      } else if (type.startsWith("Index") || "Bitmap Index Scan".equals(type)) {
        indexed.put(name, Boolean.TRUE);
      }
    }
    JsonNode plans = node.path("Plans");
    if (plans.isArray()) {
      for (JsonNode child : plans) {
        walkPlan(child, sequential, indexed);
      }
    }
  }

  private static String key(long queryId, String query) {
    return queryId == 0 ? "h" + Integer.toHexString(query.hashCode()) : "q" + queryId;
  }

  private static double round(double value) {
    return Math.round(value * 100.0) / 100.0;
  }

  private record Session(
      long startedAt, long endsAt, int minutes, Map<String, DatabaseBaseline> baseline) {}

  private record DatabaseBaseline(
      Map<String, QueryCounter> queries,
      Map<String, TableCounter> tables,
      Map<String, Long> indexes) {}

  private record QueryCounter(
      String key, String query, long calls, double totalMs, double maxMs) {}

  private record TableCounter(String table, long rows, long seqScans, long idxScans) {}

  /** Live analytics state plus previous reports. */
  public record Status(
      boolean running,
      String startedAt,
      String endsAt,
      int minutes,
      long remainingSeconds,
      int databases,
      List<ReportSummary> reports) {}

  public record ReportSummary(
      String id,
      String startedAt,
      String endedAt,
      int minutes,
      int databases,
      double totalMs) {}

  public record AnalyticsReport(
      String id,
      String startedAt,
      String endedAt,
      int minutes,
      List<DatabaseReport> databases) {}

  public record DatabaseReport(
      String shade,
      int version,
      long calls,
      double totalMs,
      double meanMs,
      List<QueryStat> queries,
      List<TableStat> tables,
      List<String> missingIndexes,
      List<String> unusedIndexes,
      List<UnindexedQuery> unindexedQueries) {}

  public record QueryStat(String query, long calls, double totalMs, double meanMs, double maxMs) {}

  public record UnindexedQuery(
      String query, String table, long calls, double totalMs, double meanMs, double maxMs) {}

  public record TableStat(String table, long rows, long seqScans, long idxScans) {}
}
