package org.randomcodemonkey.shadesql.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.randomcodemonkey.shadesql.service.McpService;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bearer token gate for /mcp. The endpoint is invisible until an API key exists. */
public class McpAuthFilter extends OncePerRequestFilter {

  private final McpService mcp;

  public McpAuthFilter(McpService mcp) {
    this.mcp = mcp;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (!mcp.enabled()) {
      response.sendError(HttpServletResponse.SC_NOT_FOUND, "MCP is disabled");
      return;
    }
    if (!mcp.authorized(request.getHeader("Authorization"))) {
      response.setHeader("WWW-Authenticate", "Bearer realm=\"shadesql\"");
      response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "invalid MCP API key");
      return;
    }
    chain.doFilter(request, response);
  }
}
