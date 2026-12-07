package org.randomcodemonkey.shadesql.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Copy-on-write storage for database data directories.
 *
 * <p>With a ZFS pool every database is a dataset, snapshots are {@code zfs snapshot} and forks are
 * {@code zfs clone}. When the host has no ZFS (no kernel module, so no {@code /dev/zfs}) the
 * entrypoint selects the {@code copy} backend, which keeps the same operations with full directory
 * copies. The backend is chosen once in the entrypoint and exported as {@code SHADESQL_STORAGE}.
 */
@Service
public class StorageService {

  private static final Logger LOGGER = LoggerFactory.getLogger(StorageService.class);
  private static final String POOL = "shadesql";
  private static final DateTimeFormatter STAMP =
      DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss").withZone(ZoneOffset.UTC);

  private final boolean zfs;
  private final Path dataDirectory;
  private final Path root;
  private final Path snapshots;
  private final Path archive;
  private final Map<String, long[]> sizes = new ConcurrentHashMap<>();

  public StorageService(
      @Value("${shadesql.data-dir:/data}") String dataDirectory,
      @Value("${shadesql.storage:copy}") String backend) {
    this.dataDirectory = Path.of(dataDirectory).toAbsolutePath().normalize();
    this.zfs = "zfs".equalsIgnoreCase(backend);
    this.root = this.dataDirectory.resolve(zfs ? "pool/shades" : "copy/shades");
    this.snapshots = this.dataDirectory.resolve("copy/snapshots");
    this.archive = this.dataDirectory.resolve(zfs ? "pool/archive" : "copy/archive");
  }

  public String backend() {
    return zfs ? "zfs" : "copy";
  }

  public Path path(String dataset) {
    return root.resolve(dataset);
  }

  public void own(String dataset) {
    run("chown", "postgres:postgres", path(dataset).toString());
  }

  public void create(String dataset) {
    sizes.remove(dataset);
    if (zfs) {
      run("zfs", "create", "-p", datasetName(dataset));
    } else {
      if (Files.exists(path(dataset))) {
        throw ApiException.conflict("data directory for " + dataset + " already exists");
      }
      try {
        Files.createDirectories(path(dataset));
      } catch (IOException e) {
        throw ApiException.failed("cannot create " + path(dataset) + ": " + e.getMessage());
      }
    }
  }

  public void destroy(String dataset) {
    sizes.remove(dataset);
    if (zfs) {
      // -R also removes archive datasets that are clones of a promoted database,
      // otherwise they would keep this dataset alive forever.
      run("zfs", "destroy", "-rR", datasetName(dataset));
    } else {
      run("rm", "-rf", path(dataset).toString());
      run("rm", "-rf", snapshots.resolve(dataset).toString());
    }
  }

  /** Creates a snapshot and returns its short name. */
  public String snapshot(String dataset, String label) {
    String name = sanitize(label == null || label.isBlank() ? "snap_" + stamp() : label);
    if (!zfs && Files.exists(snapshotPath(dataset, name))) {
      name = name + "_" + stamp();
    }
    if (zfs) {
      run("zfs", "snapshot", datasetName(dataset) + "@" + name);
    } else {
      Path target = snapshotPath(dataset, name);
      try {
        Files.createDirectories(target.getParent());
      } catch (IOException e) {
        throw ApiException.failed("cannot create " + target.getParent() + ": " + e.getMessage());
      }
      run("cp", "-a", "--reflink=auto", path(dataset).toString(), target.toString());
    }
    return name;
  }

  public List<Snapshot> snapshots(String dataset) {
    List<Snapshot> result = new ArrayList<>();
    if (zfs) {
      String output = run("zfs", "list", "-H", "-p", "-t", "snapshot", "-o", "name,creation", "-r",
          datasetName(dataset));
      String prefix = datasetName(dataset) + "@";
      for (String line : output.split("\n")) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length == 2 && parts[0].startsWith(prefix)) {
          result.add(new Snapshot(parts[0].substring(prefix.length()), Long.parseLong(parts[1])));
        }
      }
    } else {
      Path dir = snapshots.resolve(dataset);
      if (Files.isDirectory(dir)) {
        try (var stream = Files.list(dir)) {
          stream
              .filter(Files::isDirectory)
              .forEach(
                  entry -> {
                    try {
                      result.add(
                          new Snapshot(
                              entry.getFileName().toString(),
                              Files.getLastModifiedTime(entry).toMillis()));
                    } catch (IOException ignored) {
                      // the entry vanished while listing
                    }
                  });
        } catch (IOException e) {
          throw ApiException.failed("cannot list snapshots of " + dataset + ": " + e.getMessage());
        }
      }
    }
    result.sort(Comparator.comparingLong(Snapshot::createdAt).reversed());
    return result;
  }

  public void destroySnapshot(String dataset, String snapshot) {
    if (zfs) {
      run("zfs", "destroy", datasetName(dataset) + "@" + sanitize(snapshot));
    } else {
      run("rm", "-rf", snapshotPath(dataset, sanitize(snapshot)).toString());
    }
  }

  /** Creates {@code target} from {@code source} (or from one of its snapshots). */
  public void fork(String source, String snapshot, String target) {
    if (!zfs && Files.exists(path(target))) {
      throw ApiException.conflict("data directory for " + target + " already exists");
    }
    if (zfs) {
      String snap = snapshot == null || snapshot.isBlank() ? snapshot(source, "fork_" + stamp())
          : sanitize(snapshot);
      run("zfs", "clone", datasetName(source) + "@" + snap, datasetName(target));
    } else {
      Path from = snapshot == null || snapshot.isBlank()
          ? path(source)
          : snapshotPath(source, sanitize(snapshot));
      if (!Files.isDirectory(from)) {
        throw ApiException.notFound("no snapshot " + snapshot + " for " + source);
      }
      run("cp", "-a", "--reflink=auto", from.toString(), path(target).toString());
    }
  }

  /** Makes the fork's data the master's data and archives the previous master dataset. */
  public void promote(String fork, String master) {
    String stamp = stamp();
    if (zfs) {
      run("zfs", "snapshot", datasetName(master) + "@pre_promote_" + stamp);
      run("zfs", "promote", datasetName(fork));
      run("zfs", "rename", datasetName(master), POOL + "/archive/" + master + "_" + stamp);
      run("zfs", "rename", datasetName(fork), datasetName(master));
    } else {
      Path masterPath = path(master);
      Path forkPath = path(fork);
      try {
        Files.createDirectories(archive);
      } catch (IOException e) {
        throw ApiException.failed("cannot create " + archive + ": " + e.getMessage());
      }
      run("mv", masterPath.toString(), archive.resolve(master + "_" + stamp).toString());
      run("cp", "-a", "--reflink=auto", forkPath.toString(), masterPath.toString());
      run("rm", "-rf", forkPath.toString());
    }
    sizes.remove(master);
    sizes.remove(fork);
    LOGGER.info("promoted {} into {}", fork, master);
  }

  /** Bytes used by the database directory, for the UI. Cached for 30s: du walks the tree. */
  public long size(String dataset) {
    long[] cached = sizes.get(dataset);
    long now = System.currentTimeMillis();
    if (cached != null && now - cached[0] < 30_000) {
      return cached[1];
    }
    try {
      String output =
          zfs
              ? run("zfs", "list", "-H", "-p", "-o", "used", datasetName(dataset))
              : run("du", "-sb", path(dataset).toString());
      long value = Long.parseLong(output.trim().split("\\s+")[0]);
      sizes.put(dataset, new long[] {now, value});
      return value;
    } catch (RuntimeException e) {
      return 0L;
    }
  }

  public static String stamp() {
    return STAMP.format(Instant.now());
  }

  private Path snapshotPath(String dataset, String snapshot) {
    return snapshots.resolve(dataset).resolve(snapshot);
  }

  private static String datasetName(String dataset) {
    return POOL + "/shades/" + dataset;
  }

  static String sanitize(String value) {
    String clean = value.replaceAll("[^A-Za-z0-9_.-]", "_");
    if (clean.length() > 60) {
      clean = clean.substring(0, 60);
    }
    if (clean.isBlank()) {
      clean = "snap_" + stamp();
    }
    return clean;
  }

  /** Runs a command, returning stdout; fails with the output when the exit code is not zero. */
  private String run(String... command) {
    Process process = null;
    try {
      process = new ProcessBuilder(command).redirectErrorStream(true).start();
      byte[] output = process.getInputStream().readAllBytes();
      if (!process.waitFor(600, TimeUnit.SECONDS)) {
        process.destroyForcibly();
        throw ApiException.failed("timed out: " + String.join(" ", command));
      }
      String text = new String(output, StandardCharsets.UTF_8);
      if (process.exitValue() != 0) {
        LOGGER.warn("{} failed: {}", String.join(" ", command), text.trim());
        throw ApiException.failed(text.isBlank() ? String.join(" ", command) : text.trim());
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

  /** Snapshot entry shown by the API. */
  public record Snapshot(String name, long createdAt) {}
}
