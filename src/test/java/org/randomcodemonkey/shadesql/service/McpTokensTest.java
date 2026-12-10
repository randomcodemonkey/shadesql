package org.randomcodemonkey.shadesql.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class McpTokensTest {

  @Test
  void tokensAreRandomAndVerifiable() {
    String first = McpTokens.create();
    String second = McpTokens.create();

    assertThat(first).startsWith("shadesql_").isNotEqualTo(second);
    assertThat(McpTokens.matches(first, McpTokens.hash(first))).isTrue();
    assertThat(McpTokens.matches(second, McpTokens.hash(first))).isFalse();
    assertThat(McpTokens.prefix(first)).hasSize(16);
  }
}
