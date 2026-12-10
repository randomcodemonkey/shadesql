package org.randomcodemonkey.shadesql.service;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import org.randomcodemonkey.shadesql.model.Shade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Creates short lived PostgreSQL logins for MCP clients. A login is a member of the
 * shade owner, has a VALID UNTIL timestamp, and is dropped when the shade starts again.
 */
@Service
public class TempCredentialService {

  private static final Logger LOGGER = LoggerFactory.getLogger(TempCredentialService.class);
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final int MAX_TTL_MINUTES = 1440;

  private final ShadeService shades;
  private final PgService pg;
  private final String publicHost;
  private final int publicPort;

  public TempCredentialService(
      ShadeService shades,
      PgService pg,
      @Value("${shadesql.public-host:localhost}") String publicHost,
      @Value("${shadesql.public-port:4546}") int publicPort) {
    this.shades = shades;
    this.pg = pg;
    this.publicHost = publicHost;
    this.publicPort = publicPort;
  }

  public Credential create(String database, int ttlMinutes) {
    Shade shade = shades.get(database);
    if (!pg.running(shade)) {
      throw ApiException.conflict(database + " is not running");
    }
    int ttl = ttlMinutes <= 0 ? 60 : Math.min(ttlMinutes, MAX_TTL_MINUTES);
    String role = "shadesql_mcp_" + randomHex(6);
    String password = randomPassword();
    Instant expiresAt = Instant.now().plus(ttl, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);

    try {
      pg.exec(
          shade,
          "postgres",
          "CREATE ROLE "
              + PgService.quoteIdent(role)
              + " LOGIN PASSWORD "
              + PgService.quoteLiteral(password)
              + " VALID UNTIL "
              + PgService.quoteLiteral(expiresAt.toString()));
      pg.exec(
          shade,
          "postgres",
          "GRANT " + PgService.quoteIdent(shade.database()) + " TO " + PgService.quoteIdent(role));
      pg.exec(
          shade,
          "postgres",
          "GRANT CONNECT ON DATABASE "
              + PgService.quoteIdent(shade.database())
              + " TO "
              + PgService.quoteIdent(role));
    } catch (RuntimeException e) {
      try {
        pg.exec(shade, "postgres", "DROP ROLE IF EXISTS " + PgService.quoteIdent(role));
      } catch (RuntimeException ignored) {
        // the role may not have been created
      }
      throw e;
    }

    String url =
        "postgresql://"
            + role
            + ":"
            + password
            + "@"
            + publicHost
            + ":"
            + publicPort
            + "/"
            + shade.name();
    LOGGER.info("created temporary login {} for {}", role, shade.name());
    return new Credential(
        url, role, password, shade.name(), publicHost, publicPort, expiresAt.toString(), ttl);
  }

  @Scheduled(fixedDelayString = "PT5M")
  public void dropExpired() {
    for (Shade shade : shades.list()) {
      try {
        pg.dropTempRoles(shade, true);
      } catch (RuntimeException e) {
        LOGGER.debug("cannot clean temporary logins of {}: {}", shade.name(), e.getMessage());
      }
    }
  }

  private static String randomHex(int bytes) {
    byte[] raw = new byte[bytes];
    RANDOM.nextBytes(raw);
    StringBuilder hex = new StringBuilder(bytes * 2);
    for (byte value : raw) {
      hex.append(String.format("%02x", value));
    }
    return hex.toString();
  }

  private static String randomPassword() {
    byte[] bytes = new byte[24];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /** A temporary connection URL and the login it contains. */
  public record Credential(
      String url,
      String username,
      String password,
      String database,
      String host,
      int port,
      String expiresAt,
      int ttlMinutes) {}
}
