package org.randomcodemonkey.shadesql.model;

/**
 * One managed PostgreSQL database.
 *
 * @param name public shade name, the database name in the connection URL
 * @param version PostgreSQL major version (16, 17 or 18)
 * @param port loopback port of the private postgres instance
 * @param database database name inside that instance
 * @param password password of the owner role (the user in the connection URL)
 * @param adminPassword password of the postgres superuser, never exposed
 * @param createdAt creation timestamp
 * @param forkOf parent shade name, null for a root database
 * @param running whether the service should keep the instance running
 */
public record Shade(
    String name,
    int version,
    int port,
    String database,
    String password,
    String adminPassword,
    String createdAt,
    String forkOf,
    boolean running) {

  public Shade withRunning(boolean value) {
    return new Shade(
        name, version, port, database, password, adminPassword, createdAt, forkOf, value);
  }
}
