package com.eccenca.reasoner;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.eccenca.reasoner.CliTestSupport.CHAIN_TTL;
import static com.eccenca.reasoner.CliTestSupport.subClassTriple;
import static com.eccenca.reasoner.CliTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link Main}'s sub-command dispatch and exit codes, via {@link Main#run} (main()
 * itself only adds the System.exit call).
 */
class MainTest {

  @TempDir
  Path tmp;

  private PrintStream originalOut;
  private ByteArrayOutputStream stdout;

  @BeforeEach
  void captureStdout() {
    originalOut = System.out;
    stdout = new ByteArrayOutputStream();
    System.setOut(new PrintStream(stdout, true, StandardCharsets.UTF_8));
  }

  @AfterEach
  void restoreStdout() {
    System.setOut(originalOut);
  }

  private String input() throws Exception {
    return write(tmp.resolve("in.ttl"), CHAIN_TTL).toString();
  }

  @ParameterizedTest
  @ValueSource(strings = {"10", "0", "0.5"})
  void timeout_aCommandFinishingInTimeRunsNormally(String minutes) throws Exception {
    Path out = tmp.resolve("out.nt");
    assertEquals(0, Main.run(new String[] {"reason", "--timeout", minutes, "--input", input(),
        "--include-indirect", "--output", out.toString()}));
    assertTrue(Files.readString(out).contains(subClassTriple("A", "C")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"-1", "ten", "NaN", "Infinity"})
  void timeout_invalidValue_isRejected(String minutes) throws Exception {
    String in = input();
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> Main.run(new String[] {"reason", "--timeout", minutes, "--input", in,
            "--output", tmp.resolve("out.nt").toString()}));
    assertTrue(e.getMessage().contains("--timeout"), e.getMessage());
  }

  @ParameterizedTest
  @ValueSource(strings = {"reason", "REASON", "Reason"})
  void reasonCommand_isDispatchedCaseInsensitively(String command) throws Exception {
    Path out = tmp.resolve("out.nt");
    assertEquals(0, Main.run(new String[] {command, "--input", input(), "--include-indirect",
        "--output", out.toString()}));
    assertTrue(Files.readString(out).contains(subClassTriple("A", "C")));
  }

  @Test
  void legacyStyle_leadingReasonMarker_isDispatchedToReason() throws Exception {
    Path out = tmp.resolve("out.nt");
    assertEquals(0, Main.run(new String[] {"--reason", "--input", input(), "--include-indirect",
        "--output", out.toString()}));
    assertTrue(Files.readString(out).contains(subClassTriple("A", "C")));
  }

  @Test
  void legacyStyle_withoutReasonMarker_isDispatchedToReason() throws Exception {
    Path out = tmp.resolve("out.nt");
    assertEquals(0, Main.run(new String[] {"--input", input(), "--include-indirect",
        "--output", out.toString()}));
    assertTrue(Files.readString(out).contains(subClassTriple("A", "C")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"explain", "EXPLAIN"})
  void explainCommand_isDispatched(String command) throws Exception {
    Path md = tmp.resolve("out.md");
    assertEquals(0, Main.run(new String[] {command, "--input", input(),
        "--axiom", "A SubClassOf: C", "--explanation", md.toString()}));
    assertTrue(Files.readString(md).contains("## "));
  }

  @ParameterizedTest
  @ValueSource(strings = {"validate-profile", "Validate-Profile"})
  void validateProfileCommand_isDispatched(String command) throws Exception {
    assertEquals(0, Main.run(new String[] {command, "--input", input(), "--profile", "EL"}));
    assertEquals("EL", stdout.toString(StandardCharsets.UTF_8).trim());
  }

  @Test
  void unknownCommand_exitsWithCode2() throws Exception {
    assertEquals(2, Main.run(new String[] {"reduce", "--input", "x.ttl"}));
    assertEquals("", stdout.toString(StandardCharsets.UTF_8), "usage goes to stderr");
  }

  @Test
  void noArguments_exitsWithCode2() throws Exception {
    assertEquals(2, Main.run(new String[0]));
  }

  @Test
  void version_printsNameVersionAndCommitToStdout() throws Exception {
    assertEquals(0, Main.run(new String[] {"--version"}));
    // Tests run from target/classes, not from the jar, so there is no manifest to read.
    assertEquals("eccenca-reasoner unknown (commit unknown)",
        stdout.toString(StandardCharsets.UTF_8).trim());
  }

  @Test
  void versionWithOtherArguments_isNotTreatedAsVersion() {
    // Only a lone --version prints the version; otherwise it is an unknown reason argument.
    assertThrows(IllegalArgumentException.class,
        () -> Main.run(new String[] {"--version", "--input", "x.ttl"}));
  }
}
