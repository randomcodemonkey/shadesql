package org.randomcodemonkey.shadesql.controller;

import org.randomcodemonkey.shadesql.service.McpService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** MCP API key management for the web UI. */
@RestController
@RequestMapping("/api/mcp")
public class McpController {

  public record KeyRequest(String name) {}

  private final McpService mcp;

  public McpController(McpService mcp) {
    this.mcp = mcp;
  }

  @GetMapping
  public McpService.Status status() {
    return mcp.status();
  }

  @PostMapping("/keys")
  @ResponseStatus(HttpStatus.CREATED)
  public McpService.CreatedKey create(@RequestBody KeyRequest request) {
    return mcp.createKey(request == null ? null : request.name());
  }

  @DeleteMapping("/keys/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void revoke(@PathVariable String id) {
    mcp.revokeKey(id);
  }
}
