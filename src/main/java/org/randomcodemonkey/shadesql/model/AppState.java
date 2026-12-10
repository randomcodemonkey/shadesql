package org.randomcodemonkey.shadesql.model;

import java.util.ArrayList;
import java.util.List;

/** Persisted application state. Mutated only through {@code StateStore}. */
public class AppState {

  /** Managed databases in creation order. */
  public List<Shade> shades = new ArrayList<>();

  /** MCP API keys; MCP is disabled while this list is empty. */
  public List<ApiKey> apiKeys = new ArrayList<>();
}
