package org.randomcodemonkey.shadesql.model;

/**
 * One MCP API key. Only the SHA-256 hash of the bearer token is stored; the token
 * itself is shown once when it is created.
 */
public record ApiKey(String id, String name, String prefix, String hash, String createdAt) {}
