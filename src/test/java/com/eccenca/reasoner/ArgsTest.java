package com.eccenca.reasoner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link Args}, the tiny hand-rolled argument-parsing helpers shared by every
 * sub-command. These are pure functions over a String[] + index, so no ontology or reasoner
 * fixtures are needed.
 */
class ArgsTest {

  // --- requireValue -------------------------------------------------------------------------

  @Test
  void requireValue_returnsTheValueAtIndex() {
    String[] args = {"--input", "onto.owl"};
    assertEquals("onto.owl", Args.requireValue(args, 1, "--input"));
  }

  @Test
  void requireValue_throwsWhenFlagIsLastToken() {
    String[] args = {"--input"};
    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
        () -> Args.requireValue(args, 1, "--input"));
    assertTrue(ex.getMessage().contains("--input"), "message should name the offending flag");
  }

  @Test
  void requireValue_throwsWhenIndexPastEnd() {
    String[] args = {"--input", "onto.owl"};
    assertThrows(IllegalArgumentException.class,
        () -> Args.requireValue(args, 5, "--input"));
  }

  // --- readBooleanFlag ------------------------------------------------------------------------

  @Test
  void readBooleanFlag_bareFlagAtEndOfArgsMeansTrue() {
    String[] args = {"--reduce"};
    assertTrue(Args.readBooleanFlag(args, 0));
  }

  @Test
  void readBooleanFlag_bareFlagFollowedByUnrelatedFlagMeansTrue() {
    String[] args = {"--reduce", "--output", "out.owl"};
    assertTrue(Args.readBooleanFlag(args, 0));
  }

  @Test
  void readBooleanFlag_explicitTrueValue() {
    String[] args = {"--include-indirect", "true"};
    assertTrue(Args.readBooleanFlag(args, 0));
  }

  @Test
  void readBooleanFlag_explicitFalseValue() {
    String[] args = {"--include-indirect", "false"};
    assertFalse(Args.readBooleanFlag(args, 0));
  }

  @Test
  void readBooleanFlag_explicitValueIsCaseInsensitive() {
    String[] args = {"--include-indirect", "FALSE"};
    assertFalse(Args.readBooleanFlag(args, 0));

    String[] args2 = {"--include-indirect", "True"};
    assertTrue(Args.readBooleanFlag(args2, 0));
  }

  // --- maybeConsumeBooleanValue ---------------------------------------------------------------

  @Test
  void maybeConsumeBooleanValue_advancesPastExplicitBooleanToken() {
    String[] args = {"--reduce", "false", "--output", "out.owl"};
    assertEquals(1, Args.maybeConsumeBooleanValue(args, 0));
  }

  @Test
  void maybeConsumeBooleanValue_doesNotAdvancePastNonBooleanToken() {
    String[] args = {"--reduce", "--output", "out.owl"};
    assertEquals(0, Args.maybeConsumeBooleanValue(args, 0));
  }

  @Test
  void maybeConsumeBooleanValue_doesNotAdvancePastEndOfArgs() {
    String[] args = {"--reduce"};
    assertEquals(0, Args.maybeConsumeBooleanValue(args, 0));
  }

  /**
   * Regression test for the exact pattern every boolean option in ReasonCommand uses:
   * "read, then consume if it was an explicit value". Confirms the pair behaves correctly
   * together, not just individually.
   */
  @Test
  void readBooleanFlagAndMaybeConsume_workTogetherForBareFlag() {
    String[] args = {"--reduce", "--output", "out.owl"};
    int i = 0;
    boolean value = Args.readBooleanFlag(args, i);
    i = Args.maybeConsumeBooleanValue(args, i);
    assertTrue(value);
    assertEquals(0, i, "bare flag should not consume the next token");
  }

  @Test
  void readBooleanFlagAndMaybeConsume_workTogetherForExplicitValue() {
    String[] args = {"--reduce", "false", "--output", "out.owl"};
    int i = 0;
    boolean value = Args.readBooleanFlag(args, i);
    i = Args.maybeConsumeBooleanValue(args, i);
    assertFalse(value);
    assertEquals(1, i, "explicit value should be consumed so the loop skips it");
  }

  // --- strictness -----------------------------------------------------------------------------

  @Test
  void readBooleanFlag_nonBooleanValue_isRejected() {
    String[] args = {"--include-indirect", "yes"};
    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
        () -> Args.readBooleanFlag(args, 0));
    assertTrue(ex.getMessage().contains("--include-indirect"), ex.getMessage());
    assertTrue(ex.getMessage().contains("yes"), ex.getMessage());
  }

  // --- multi-valued flags -------------------------------------------------------------------

  @Test
  void lastValueIndex_coversEveryValueUpToTheNextFlag() {
    String[] args = {"-A", "subclass", "classassertion", "--reduce"};
    int last = Args.lastValueIndex(args, 0, "-A");
    assertEquals(2, last);
    assertEquals("subclass classassertion", Args.joinValues(args, 0, last));
  }

  @Test
  void lastValueIndex_runsToEndOfArgs() {
    String[] args = {"-A", "subclass", "classassertion"};
    assertEquals(2, Args.lastValueIndex(args, 0, "-A"));
  }

  @Test
  void lastValueIndex_withoutValue_isRejected() {
    String[] args = {"-A", "--reduce"};
    assertThrows(IllegalArgumentException.class, () -> Args.lastValueIndex(args, 0, "-A"));
  }

  // --- requireInt -----------------------------------------------------------------------------

  @Test
  void requireInt_parsesAndRejects() {
    assertEquals(3, Args.requireInt("3", "--max"));
    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
        () -> Args.requireInt("abc", "--max"));
    assertEquals("--max must be an integer, got \"abc\"", ex.getMessage());
  }
}
