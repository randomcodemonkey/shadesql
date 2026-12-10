package org.randomcodemonkey.shadesql.service;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.randomcodemonkey.shadesql.model.ApiKey;
import org.randomcodemonkey.shadesql.model.AppState;
import org.randomcodemonkey.shadesql.model.Shade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * MCP server and the API keys that gate it. With no keys the endpoint returns 404 and the
 * MCP server is never built; with at least one key the tools below are exposed at /mcp.
 */
@Service
public class McpService {

  private static final Logger LOGGER = LoggerFactory.getLogger(McpService.class);

  private final StateStore store;
  private final ShadeService shades;
  private final AnalyticsService analytics;
  private final TempCredentialService credentials;
  private final HttpServletStreamableServerTransportProvider transport;
  private final ObjectMapper mapper;
  private final List<McpServerFeatures.SyncToolSpecification> tools;

  private volatile McpSyncServer server;

  public McpService(
      StateStore store,
      ShadeService shades,
      AnalyticsService analytics,
      TempCredentialService credentials,
      HttpServletStreamableServerTransportProvider transport,
      @Qualifier("jsonObjectMapper") ObjectMapper mapper) {
    this.store = store;
    this.shades = shades;
    this.analytics = analytics;
    this.credentials = credentials;
    this.transport = transport;
    this.mapper = mapper;
    this.tools = tools();
  }

  @EventListener(ApplicationReadyEvent.class)
  public synchronized void boot() {
    if (enabled()) {
      ensureStarted();
    } else {
      LOGGER.info("MCP disabled: create an API key in the MCP page to enable it");
    }
  }

  @PreDestroy
  public synchronized void shutdown() {
    if (server != null) {
      server.closeGracefully();
      server = null;
    }
  }

  public boolean enabled() {
    return !keys().isEmpty();
  }

  public boolean authorized(String authorization) {
    if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
      return false;
    }
    String token = authorization.substring(7).trim();
    if (token.isEmpty()) {
      return false;
    }
    for (ApiKey key : keys()) {
      if (McpTokens.matches(token, key.hash())) {
        return true;
      }
    }
    return false;
  }

  public Status status() {
    return new Status(
        enabled(),
        "/mcp",
        keys().stream()
            .map(key -> new KeyView(key.id(), key.name(), key.prefix(), key.createdAt()))
            .toList());
  }

  public synchronized CreatedKey createKey(String name) {
    String clean = name == null ? "" : name.trim();
    if (clean.isEmpty() || clean.length() > 64) {
      throw ApiException.badRequest("key name must be 1-64 characters");
    }
    List<ApiKey> existing = keys();
    if (existing.stream().anyMatch(key -> key.name().equalsIgnoreCase(clean))) {
      throw ApiException.conflict("an MCP key named " + clean + " already exists");
    }

    String token = McpTokens.create();
    ApiKey key =
        new ApiKey(
            UUID.randomUUID().toString(),
            clean,
            McpTokens.prefix(token),
            McpTokens.hash(token),
            Instant.now().toString());
    store.mutate(state -> state.apiKeys.add(key));
    ensureStarted();
    LOGGER.info("created MCP key {} ({})", key.name(), key.id());
    return new CreatedKey(key.id(), key.name(), key.prefix(), key.createdAt(), token);
  }

  public synchronized void revokeKey(String id) {
    boolean present = store.read(state -> state.apiKeys.stream().anyMatch(key -> key.id().equals(id)));
    if (!present) {
      throw ApiException.notFound("no MCP key with id " + id);
    }
    store.mutate(state -> state.apiKeys.removeIf(key -> key.id().equals(id)));
    LOGGER.info("revoked MCP key {}", id);
    if (!enabled()) {
      // Keep the transport provider registered, but the filter makes /mcp unreachable.
      LOGGER.info("MCP disabled: no API keys remain");
    }
  }

  private List<ApiKey> keys() {
    return store.read(
        state -> {
          List<ApiKey> result = new ArrayList<>(state.apiKeys == null ? List.of() : state.apiKeys);
          result.sort(Comparator.comparing(ApiKey::createdAt).reversed());
          return result;
        });
  }

  private synchronized void ensureStarted() {
    if (server != null || !enabled()) {
      return;
    }
    server =
        McpServer.sync(transport)
            .serverInfo("shadesql", version())
            .instructions(
                "Manage ShadeSQL PostgreSQL databases. Call list_databases first, then use "
                    + "create_database, fork_database, promote_database, snapshot_database, "
                    + "read_schema, connection_url and the analytics tools.")
            .capabilities(ServerCapabilities.builder().tools(false).build())
            .tools(tools)
            .build();
    LOGGER.info("MCP enabled at /mcp with {} tools", tools.size());
  }

  private static String version() {
    String version = McpService.class.getPackage().getImplementationVersion();
    return version == null ? "dev" : version;
  }

  private List<McpServerFeatures.SyncToolSpecification> tools() {
    List<McpServerFeatures.SyncToolSpecification> list = new ArrayList<>();

    list.add(
        tool(
            "list_databases",
            "List databases",
            "List ShadeSQL PostgreSQL databases with version, running status and size.",
            Map.of(),
            List.of(),
            true,
            args ->
                shades.views().stream()
                    .map(McpService::database)
                    .toList()));

    Map<String, Object> create = new LinkedHashMap<>();
    create.put("name", prop("string", "New database name: a-z, 0-9 and _, starting with a letter."));
    create.put("version", integer("PostgreSQL major version.", 17, 16, 18, List.of(16, 17, 18)));
    list.add(
        tool(
            "create_database",
            "Create database",
            "Create a new PostgreSQL database (shade) with extensions and an owner login.",
            create,
            List.of("name"),
            false,
            args -> database(shades.create(str(args, "name", true), intArg(args, "version", 17)))));

    Map<String, Object> fork = new LinkedHashMap<>();
    fork.put("database", prop("string", "Source database to fork."));
    fork.put("name", prop("string", "Name of the new fork."));
    fork.put("snapshot", prop("string", "Optional snapshot to fork from instead of current state."));
    list.add(
        tool(
            "fork_database",
            "Fork database",
            "Fork a database, optionally from a named snapshot. Creates a full copy-on-write copy.",
            fork,
            List.of("database", "name"),
            false,
            args ->
                database(
                    shades.fork(
                        str(args, "database", true),
                        str(args, "name", true),
                        str(args, "snapshot", false)))));

    list.add(
        tool(
            "promote_database",
            "Promote fork",
            "Promote a fork back into its master database name. The fork disappears.",
            Map.of("database", prop("string", "Fork database to promote.")),
            List.of("database"),
            false,
            args -> database(shades.promote(str(args, "database", true)))));

    list.add(
        tool(
            "list_snapshots",
            "List snapshots",
            "List ZFS snapshots of a database that can be forked from or deleted.",
            Map.of("database", prop("string", "Database name.")),
            List.of("database"),
            true,
            args -> shades.snapshots(str(args, "database", true))));

    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("database", prop("string", "Database name."));
    snapshot.put("label", prop("string", "Optional snapshot label."));
    list.add(
        tool(
            "snapshot_database",
            "Snapshot database",
            "Create a ZFS snapshot of a database. The database is briefly stopped while snapshotting.",
            snapshot,
            List.of("database"),
            false,
            args ->
                shades.createSnapshot(
                    str(args, "database", true), str(args, "label", false))));

    Map<String, Object> deleteSnapshot = new LinkedHashMap<>();
    deleteSnapshot.put("database", prop("string", "Database name."));
    deleteSnapshot.put("snapshot", prop("string", "Snapshot name to delete."));
    list.add(
        tool(
            "delete_snapshot",
            "Delete snapshot",
            "Delete a ZFS snapshot. This cannot be undone.",
            deleteSnapshot,
            List.of("database", "snapshot"),
            false,
            args -> {
              shades.deleteSnapshot(
                  str(args, "database", true), str(args, "snapshot", true));
              return Map.of("deleted", true);
            }));

    list.add(
        tool(
            "read_schema",
            "Read schema",
            "Read tables, indexes and foreign keys of a running database, including row estimates and sizes.",
            Map.of("database", prop("string", "Database name.")),
            List.of("database"),
            true,
            args -> shades.schema(str(args, "database", true))));

    Map<String, Object> connection = new LinkedHashMap<>();
    connection.put("database", prop("string", "Running database name."));
    connection.put(
        "ttl_minutes",
        integer(
            "Credential lifetime in minutes. It is also dropped when the database restarts.",
            60,
            1,
            1440,
            null));
    list.add(
        tool(
            "connection_url",
            "Temporary connection URL",
            "Get a PostgreSQL connection URL for a running database. Creates a temporary login "
                + "that expires after the TTL and is revoked when the database restarts.",
            connection,
            List.of("database"),
            false,
            args -> credentials.create(str(args, "database", true), intArg(args, "ttl_minutes", 60))));

    Map<String, Object> startAnalytics = new LinkedHashMap<>();
    startAnalytics.put(
        "minutes", integer("Collection window in minutes.", 5, 1, 120, null));
    list.add(
        tool(
            "start_analytics",
            "Start analytics",
            "Start an analytics window over all running databases using pg_stat_statements and table/index counters.",
            startAnalytics,
            List.of(),
            false,
            args -> analytics.start(intArg(args, "minutes", 5))));

    list.add(
        tool(
            "analytics_status",
            "Analytics status",
            "Read analytics status and the list of completed reports (query time, missing indexes, unindexed scans).",
            Map.of(),
            List.of(),
            true,
            args -> analytics.status()));

    list.add(
        tool(
            "analytics_report",
            "Read analytics report",
            "Read one completed analytics report by id.",
            Map.of("id", prop("string", "Report id from analytics_status.")),
            List.of("id"),
            true,
            args -> analytics.report(str(args, "id", true))));

    return list;
  }

  private McpServerFeatures.SyncToolSpecification tool(
      String name,
      String title,
      String description,
      Map<String, Object> properties,
      List<String> required,
      boolean readOnly,
      Function<Map<String, Object>, Object> handler) {
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    schema.put("properties", properties);
    if (!required.isEmpty()) {
      schema.put("required", required);
    }
    Tool tool =
        Tool.builder(name, schema)
            .title(title)
            .description(description)
            .annotations(ToolAnnotations.builder().readOnlyHint(readOnly).build())
            .build();
    return McpServerFeatures.SyncToolSpecification.builder()
        .tool(tool)
        .callHandler((exchange, request) -> call(name, request, handler))
        .build();
  }

  private CallToolResult call(
      String name, CallToolRequest request, Function<Map<String, Object>, Object> handler) {
    try {
      Object result = handler.apply(request.arguments() == null ? Map.of() : request.arguments());
      String text = mapper.writeValueAsString(result);
      return CallToolResult.builder()
          .content(List.of(TextContent.builder(text).build()))
          .structuredContent(result)
          .isError(false)
          .build();
    } catch (ApiException e) {
      return error(e.getMessage());
    } catch (RuntimeException e) {
      LOGGER.warn("MCP tool {} failed: {}", name, e.getMessage());
      return error(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
    }
  }

  private static CallToolResult error(String message) {
    return CallToolResult.builder()
        .content(List.of(TextContent.builder(message).build()))
        .isError(true)
        .build();
  }

  private static Map<String, Object> prop(String type, String description) {
    return Map.of("type", type, "description", description);
  }

  private static Map<String, Object> integer(
      String description, int def, int min, int max, List<Integer> values) {
    Map<String, Object> property = new LinkedHashMap<>();
    property.put("type", "integer");
    property.put("description", description);
    property.put("default", def);
    property.put("minimum", min);
    property.put("maximum", max);
    if (values != null) {
      property.put("enum", values);
    }
    return property;
  }

  private static String str(Map<String, Object> args, String name, boolean required) {
    Object value = args.get(name);
    if (value == null || value.toString().isBlank()) {
      if (required) {
        throw ApiException.badRequest(name + " is required");
      }
      return null;
    }
    return value.toString().trim();
  }

  private static int intArg(Map<String, Object> args, String name, int def) {
    Object value = args.get(name);
    if (value == null) {
      return def;
    }
    if (value instanceof Number number) {
      return number.intValue();
    }
    try {
      return Integer.parseInt(value.toString());
    } catch (NumberFormatException e) {
      throw ApiException.badRequest(name + " must be an integer");
    }
  }

  private static DatabaseInfo database(ShadeService.ShadeView shade) {
    return new DatabaseInfo(
        shade.name(),
        shade.version(),
        shade.status(),
        shade.backend(),
        shade.username(),
        shade.createdAt(),
        shade.forkOf(),
        shade.bytes(),
        shade.activeConnections());
  }

  /** Public database summary; does not expose the stored owner password or URL. */
  public record DatabaseInfo(
      String name,
      int version,
      String status,
      String backend,
      String username,
      String createdAt,
      String forkOf,
      long bytes,
      long activeConnections) {}

  public record KeyView(String id, String name, String prefix, String createdAt) {}

  public record CreatedKey(String id, String name, String prefix, String createdAt, String token) {}

  public record Status(boolean enabled, String endpoint, List<KeyView> keys) {}
}
