package org.randomcodemonkey.shadesql.controller;

import java.util.List;
import org.randomcodemonkey.shadesql.service.ApiException;
import org.randomcodemonkey.shadesql.service.LogStreamer;
import org.randomcodemonkey.shadesql.service.ShadeService;
import org.randomcodemonkey.shadesql.service.ShadeService.CreatedUser;
import org.randomcodemonkey.shadesql.service.ShadeService.SchemaInfo;
import org.randomcodemonkey.shadesql.service.ShadeService.ShadeView;
import org.randomcodemonkey.shadesql.service.ShadeService.UserView;
import org.randomcodemonkey.shadesql.service.StorageService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Database CRUD, snapshots, forks, promotion, schema and users. */
@RestController
@RequestMapping("/api/shades")
public class ShadesController {

  public record CreateRequest(String name, Integer version) {}

  public record ForkRequest(String name, String snapshot) {}

  public record SnapshotRequest(String name) {}

  public record UserRequest(String username, String password) {}

  public record ImportRequest(
      String name,
      String host,
      Integer port,
      String database,
      String username,
      String password) {}

  private final ShadeService shades;
  private final LogStreamer logs;

  public ShadesController(ShadeService shades, LogStreamer logs) {
    this.shades = shades;
    this.logs = logs;
  }

  @GetMapping
  public List<ShadeView> list() {
    return shades.views();
  }

  @GetMapping("/{name}")
  public ShadeView get(@PathVariable String name) {
    return shades.view(shades.get(name));
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public ShadeView create(@RequestBody CreateRequest request) {
    return shades.create(request.name(), request.version() == null ? 17 : request.version());
  }

  @PostMapping("/import")
  @ResponseStatus(HttpStatus.CREATED)
  public ShadeView importDatabase(@RequestBody ImportRequest request) {
    return shades.importDatabase(
        new ShadeService.ImportRequest(
            request.name(),
            request.host(),
            request.port(),
            request.database(),
            request.username(),
            request.password()));
  }

  @DeleteMapping("/{name}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void remove(@PathVariable String name) {
    shades.remove(name);
  }

  @PostMapping("/{name}/{action}")
  public ShadeView action(@PathVariable String name, @PathVariable String action) {
    return switch (action) {
      case "start" -> shades.start(name);
      case "stop" -> shades.stop(name);
      case "restart" -> {
        shades.stop(name);
        yield shades.start(name);
      }
      default -> throw ApiException.badRequest("unknown action: " + action);
    };
  }

  @GetMapping(value = "/{name}/logs", produces = LogStreamer.SSE)
  public SseEmitter logs(@PathVariable String name) {
    return logs.stream(name);
  }

  @GetMapping("/{name}/schema")
  public SchemaInfo schema(@PathVariable String name) {
    return shades.schema(name);
  }

  @GetMapping("/{name}/snapshots")
  public List<StorageService.Snapshot> snapshots(@PathVariable String name) {
    return shades.snapshots(name);
  }

  @PostMapping("/{name}/snapshots")
  @ResponseStatus(HttpStatus.CREATED)
  public StorageService.Snapshot snapshot(
      @PathVariable String name, @RequestBody(required = false) SnapshotRequest request) {
    return shades.createSnapshot(name, request == null ? null : request.name());
  }

  @DeleteMapping("/{name}/snapshots/{snapshot}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteSnapshot(@PathVariable String name, @PathVariable String snapshot) {
    shades.deleteSnapshot(name, snapshot);
  }

  @PostMapping("/{name}/fork")
  @ResponseStatus(HttpStatus.CREATED)
  public ShadeView fork(@PathVariable String name, @RequestBody ForkRequest request) {
    return shades.fork(name, request.name(), request.snapshot());
  }

  @PostMapping("/{name}/promote")
  public ShadeView promote(@PathVariable String name) {
    return shades.promote(name);
  }

  @GetMapping("/{name}/users")
  public List<UserView> users(@PathVariable String name) {
    return shades.users(name);
  }

  @PostMapping("/{name}/users")
  @ResponseStatus(HttpStatus.CREATED)
  public CreatedUser createUser(@PathVariable String name, @RequestBody UserRequest request) {
    return shades.createUser(name, request.username(), request.password());
  }

  @PutMapping("/{name}/users/{user}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void setPassword(
      @PathVariable String name, @PathVariable String user, @RequestBody UserRequest request) {
    shades.setPassword(name, user, request.password());
  }

  @DeleteMapping("/{name}/users/{user}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteUser(@PathVariable String name, @PathVariable String user) {
    shades.deleteUser(name, user);
  }
}
