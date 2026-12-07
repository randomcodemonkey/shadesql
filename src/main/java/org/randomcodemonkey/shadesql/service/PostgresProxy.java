package org.randomcodemonkey.shadesql.service;

import jakarta.annotation.PostConstruct;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import org.randomcodemonkey.shadesql.model.Shade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * PostgreSQL protocol proxy: reads the database name from the startup packet and forwards the raw
 * connection to the matching private instance. No SQL is parsed and no TLS is terminated.
 */
@Service
public class PostgresProxy {

  private static final Logger LOGGER = LoggerFactory.getLogger(PostgresProxy.class);

  private final ShadeService shades;
  private final int port;

  public PostgresProxy(ShadeService shades, @Value("${shadesql.proxy-port:5432}") int port) {
    this.shades = shades;
    this.port = port;
  }

  @PostConstruct
  public void start() {
    Thread.ofVirtual().name("shadesql-proxy").start(this::acceptLoop);
  }

  private void acceptLoop() {
    try (ServerSocket server = new ServerSocket()) {
      server.setReuseAddress(true);
      server.bind(new InetSocketAddress("0.0.0.0", port));
      LOGGER.info("postgres proxy listening on :{}", port);
      while (!server.isClosed()) {
        Socket client = server.accept();
        Thread.ofVirtual().start(() -> handle(client));
      }
    } catch (IOException e) {
      LOGGER.error("postgres proxy stopped: {}", e.getMessage());
    }
  }

  private void handle(Socket client) {
    try (client) {
      client.setTcpNoDelay(true);
      DataInputStream in = new DataInputStream(client.getInputStream());
      OutputStream out = client.getOutputStream();

      StartupPacket packet = StartupPacket.read(in);
      if (packet.code == StartupPacket.SSL_REQUEST
          || packet.code == StartupPacket.GSSENC_REQUEST) {
        out.write('N');
        out.flush();
        packet = StartupPacket.read(in);
      }
      if (packet.code == StartupPacket.CANCEL_REQUEST) {
        return;
      }

      String requested =
          packet.params.getOrDefault("database", packet.params.getOrDefault("user", ""));
      Shade shade = shades.route(requested);
      if (shade == null) {
        out.write(StartupPacket.error("3D000", "database \"" + requested + "\" does not exist"));
        out.flush();
        return;
      }

      packet.params.put("database", shade.database());
      try (Socket backend = new Socket()) {
        backend.setTcpNoDelay(true);
        backend.connect(new InetSocketAddress("127.0.0.1", shade.port()), 3000);
        OutputStream backendOut = backend.getOutputStream();
        backendOut.write(packet.encode());
        backendOut.flush();
        relay(in, backendOut, backend.getInputStream(), out);
      } catch (IOException e) {
        out.write(StartupPacket.error("57P03", "database \"" + requested + "\" is not available"));
        out.flush();
      }
    } catch (IOException e) {
      LOGGER.debug("client connection ended: {}", e.getMessage());
    }
  }

  private static void relay(InputStream clientIn, OutputStream backendOut,
      InputStream backendIn, OutputStream clientOut) {
    Thread up = Thread.ofVirtual().start(() -> copy(clientIn, backendOut));
    try {
      copy(backendIn, clientOut);
    } finally {
      try {
        up.join(5000);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static void copy(InputStream in, OutputStream out) {
    byte[] buffer = new byte[16384];
    try {
      int read;
      while ((read = in.read(buffer)) >= 0) {
        out.write(buffer, 0, read);
        out.flush();
      }
    } catch (IOException ignored) {
      // one side closed; the relay ends
    }
  }
}
