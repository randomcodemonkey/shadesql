package org.randomcodemonkey.shadesql.service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Streams one database's postgres log to SSE clients. */
@Service
public class LogStreamer {

  private static final Logger LOGGER = LoggerFactory.getLogger(LogStreamer.class);
  public static final String SSE = MediaType.TEXT_EVENT_STREAM_VALUE;

  private final ShadeService shades;
  private final PgService pg;

  public LogStreamer(ShadeService shades, PgService pg) {
    this.shades = shades;
    this.pg = pg;
  }

  public SseEmitter stream(String name) {
    shades.get(name);
    SseEmitter emitter = new SseEmitter(0L);
    Process process;
    try {
      process =
          new ProcessBuilder("tail", "-n", "200", "-F", pg.logPath(name))
              .redirectError(ProcessBuilder.Redirect.DISCARD)
              .start();
    } catch (Exception e) {
      emitter.completeWithError(e);
      return emitter;
    }
    Thread.ofVirtual()
        .start(
            () -> {
              try (BufferedReader input =
                  new BufferedReader(
                      new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = input.readLine()) != null) {
                  emitter.send(SseEmitter.event().name("log").data(line));
                }
              } catch (Exception e) {
                // client went away or tail ended; either way the stream is over
              } finally {
                process.destroyForcibly();
                emitter.complete();
              }
            });
    emitter.onCompletion(process::destroyForcibly);
    emitter.onTimeout(process::destroyForcibly);
    emitter.onError(error -> process.destroyForcibly());
    LOGGER.debug("log stream started for {}", name);
    return emitter;
  }
}
