package com.eccenca.reasoner.orchestrator.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link OptionsHelper}, the small Map&lt;String,String&gt; reading helper shared by
 * {@code ReasonOperation} and {@code ReduceOperation} for interpreting the options map built up
 * by {@code ReasonCommand}.
 */
class OptionsHelperTest {

  // --- getOption(options, key) -------------------------------------------------------------

  @Test
  void getOption_returnsValueWhenPresent() {
    Map<String, String> options = Map.of("axiom-generators", "subclass equivalentclass");
    assertEquals("subclass equivalentclass", OptionsHelper.getOption(options, "axiom-generators"));
  }

  @Test
  void getOption_returnsNullWhenKeyMissing() {
    Map<String, String> options = Map.of("some-other-key", "value");
    assertNull(OptionsHelper.getOption(options, "axiom-generators"));
  }

  @Test
  void getOption_returnsNullWhenMapIsNull() {
    assertNull(OptionsHelper.getOption(null, "axiom-generators"));
  }

  // --- getOption(options, key, defaultValue) --------------------------------------------------

  @Test
  void getOptionWithDefault_returnsValueWhenPresent() {
    Map<String, String> options = Map.of("exclude-tautologies", "structural");
    assertEquals("structural",
        OptionsHelper.getOption(options, "exclude-tautologies", "false"));
  }

  @Test
  void getOptionWithDefault_returnsDefaultWhenKeyMissing() {
    Map<String, String> options = Map.of("some-other-key", "value");
    assertEquals("false", OptionsHelper.getOption(options, "exclude-tautologies", "false"));
  }

  @Test
  void getOptionWithDefault_returnsDefaultWhenMapIsNull() {
    assertEquals("false", OptionsHelper.getOption(null, "exclude-tautologies", "false"));
  }

  @Test
  void getOptionWithDefault_doesNotFallBackWhenValueIsPresentButEmpty() {
    // An explicit empty-string value is still "present" and should win over the default.
    Map<String, String> options = new HashMap<>();
    options.put("catalog", "");
    assertEquals("", OptionsHelper.getOption(options, "catalog", "fallback.xml"));
  }

  // --- optionIsTrue -----------------------------------------------------------------------

  @ParameterizedTest
  @ValueSource(strings = {"true", "TRUE", "True", "yes", "YES", "Yes"})
  void optionIsTrue_recognizesTrueAndYesCaseInsensitively(String value) {
    Map<String, String> options = Map.of("include-indirect", value);
    assertTrue(OptionsHelper.optionIsTrue(options, "include-indirect"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "FALSE", "no", "NO", "0", "on", "enabled", ""})
  void optionIsTrue_isFalseForAnythingElse(String value) {
    Map<String, String> options = Map.of("include-indirect", value);
    assertFalse(OptionsHelper.optionIsTrue(options, "include-indirect"));
  }

  @Test
  void optionIsTrue_toleratesSurroundingWhitespace() {
    Map<String, String> options = Map.of("include-indirect", "  true  ");
    assertTrue(OptionsHelper.optionIsTrue(options, "include-indirect"));
  }

  @Test
  void optionIsTrue_falseWhenKeyMissing() {
    Map<String, String> options = Map.of("some-other-key", "true");
    assertFalse(OptionsHelper.optionIsTrue(options, "include-indirect"));
  }

  @Test
  void optionIsTrue_falseWhenMapIsNull() {
    assertFalse(OptionsHelper.optionIsTrue(null, "include-indirect"));
  }
}
