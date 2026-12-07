package org.randomcodemonkey.shadesql.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StartupPacketTest {

  @Test
  void roundTripsStartupParameters() throws IOException {
    Map<String, String> params = new LinkedHashMap<>();
    params.put("user", "alice");
    params.put("database", "fork_one");
    params.put("application_name", "psql");
    byte[] encoded = new StartupPacket(StartupPacket.PROTOCOL_3, params).encode();

    StartupPacket parsed =
        StartupPacket.read(new DataInputStream(new ByteArrayInputStream(encoded)));

    assertEquals(StartupPacket.PROTOCOL_3, parsed.code);
    assertEquals("alice", parsed.params.get("user"));
    assertEquals("fork_one", parsed.params.get("database"));
    assertEquals("psql", parsed.params.get("application_name"));

    parsed.params.put("database", "master");
    StartupPacket rewritten =
        StartupPacket.read(new DataInputStream(new ByteArrayInputStream(parsed.encode())));
    assertEquals("master", rewritten.params.get("database"));
    assertEquals("alice", rewritten.params.get("user"));
  }

  @Test
  void errorResponseCarriesSqlState() {
    byte[] error =
        StartupPacket.error("3D000", "database \"missing\" does not exist");

    assertEquals('E', error[0]);
    int length = ((error[1] & 0xff) << 24) | ((error[2] & 0xff) << 16)
        | ((error[3] & 0xff) << 8) | (error[4] & 0xff);
    assertEquals(error.length - 1, length);
    String body = new String(error, 5, error.length - 5, StandardCharsets.UTF_8);
    assertTrue(body.contains("3D000"));
    assertTrue(body.contains("does not exist"));
  }
}
