package org.randomcodemonkey.shadesql.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import org.randomcodemonkey.shadesql.model.AppState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/** Reads and writes the single JSON state file, atomically. All access is serialized. */
@Component
public class StateStore {

  private static final Logger LOGGER = LoggerFactory.getLogger(StateStore.class);

  private final ObjectMapper mapper;
  private final Path dataDirectory;
  private final Path stateFile;
  private final AppState state;

  public StateStore(
      @Value("${shadesql.data-dir:/data}") String dataDirectory,
      @Qualifier("jsonObjectMapper") ObjectMapper mapper) {
    this.mapper = mapper.rebuild().enable(SerializationFeature.INDENT_OUTPUT).build();
    this.dataDirectory = Path.of(dataDirectory).toAbsolutePath().normalize();
    this.stateFile = this.dataDirectory.resolve("state.json");
    this.state = load();
  }

  public Path dataDirectory() {
    return dataDirectory;
  }

  public synchronized <T> T read(Function<AppState, T> reader) {
    return reader.apply(state);
  }

  public synchronized void mutate(Consumer<AppState> mutation) {
    mutation.accept(state);
    save();
  }

  private AppState load() {
    try {
      Files.createDirectories(dataDirectory);
      if (!Files.exists(stateFile)) {
        return new AppState();
      }
      AppState loaded = mapper.readValue(Files.readString(stateFile), AppState.class);
      if (loaded.shades == null) {
        loaded.shades = new ArrayList<>();
      }
      if (loaded.apiKeys == null) {
        loaded.apiKeys = new ArrayList<>();
      }
      LOGGER.info(
          "Loaded {} databases and {} MCP keys from {}",
          loaded.shades.size(),
          loaded.apiKeys.size(),
          stateFile);
      return loaded;
    } catch (IOException e) {
      throw new UncheckedIOException("cannot read " + stateFile, e);
    } catch (RuntimeException e) {
      throw new IllegalStateException("corrupt state file " + stateFile + ": " + e.getMessage(), e);
    }
  }

  private void save() {
    try {
      Files.createDirectories(dataDirectory);
      Path tmp = stateFile.resolveSibling("state.json.tmp");
      Files.writeString(tmp, mapper.writeValueAsString(state), StandardCharsets.UTF_8);
      Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException e) {
      throw new UncheckedIOException("cannot write " + stateFile, e);
    }
  }
}
