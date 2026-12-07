package org.randomcodemonkey.shadesql.config;

import org.randomcodemonkey.genus.config.BaseWebSecurityConfig;
import org.springframework.context.annotation.Configuration;

/** Genus security defaults: local login, SPA friendly CSRF, session cookie. */
@Configuration
public class WebSecurityConfig extends BaseWebSecurityConfig {}
