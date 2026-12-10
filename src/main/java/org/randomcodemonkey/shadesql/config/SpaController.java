package org.randomcodemonkey.shadesql.config;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Serves the React SPA for its client-side routes. */
@Controller
public class SpaController {

  @GetMapping({
    "/",
    "/shades",
    "/shades/{name}",
    "/shades/{name}/{tab}",
    "/analytics",
    "/mcp-keys",
    "/auth/login"
  })
  public String index() {
    return "forward:/index.html";
  }
}
