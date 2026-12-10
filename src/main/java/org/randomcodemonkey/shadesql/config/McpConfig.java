package org.randomcodemonkey.shadesql.config;

import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import org.randomcodemonkey.shadesql.service.McpService;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Registers the MCP streamable HTTP endpoint and its bearer token filter. */
@Configuration
public class McpConfig {

  @Bean
  public HttpServletStreamableServerTransportProvider mcpTransport() {
    return HttpServletStreamableServerTransportProvider.builder().mcpEndpoint("/mcp").build();
  }

  @Bean
  public ServletRegistrationBean<HttpServletStreamableServerTransportProvider> mcpServlet(
      HttpServletStreamableServerTransportProvider transport) {
    ServletRegistrationBean<HttpServletStreamableServerTransportProvider> registration =
        new ServletRegistrationBean<>(transport, "/mcp");
    registration.setName("shadesql-mcp");
    registration.setAsyncSupported(true);
    registration.setLoadOnStartup(1);
    return registration;
  }

  @Bean
  public FilterRegistrationBean<McpAuthFilter> mcpAuthFilter(McpService mcp) {
    FilterRegistrationBean<McpAuthFilter> registration =
        new FilterRegistrationBean<>(new McpAuthFilter(mcp));
    registration.addUrlPatterns("/mcp");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
    return registration;
  }
}
