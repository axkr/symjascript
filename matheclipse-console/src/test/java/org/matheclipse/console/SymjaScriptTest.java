package org.matheclipse.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The command line of <code>symjascript</code>: how work is asked for, what a script sees of it and
 * what the process ends with.
 *
 * <p>
 * These drive {@link SymjaScript#runConsole(String[], PrintWriter, PrintWriter)}, which is
 * {@code main} without the {@link System#exit(int)}, and read what a script printed off
 * {@code System.out} - a script speaks through {@code Print[]}, which the engine writes there.
 */
public class SymjaScriptTest {

  /** What one console run produced. */
  private static class Run {
    final int status;
    final String out;

    Run(int status, String out) {
      this.status = status;
      this.out = out;
    }
  }

  private static Run run(String... args) {
    return runWithStdin("", args);
  }

  private static Run runWithStdin(String stdin, String... args) {
    PrintStream originalOut = System.out;
    InputStream originalIn = System.in;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    StringWriter consoleOut = new StringWriter();
    StringWriter consoleErr = new StringWriter();
    try {
      System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
      System.setIn(new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)));
      int status = SymjaScript.runConsole(args, new PrintWriter(consoleOut, true),
          new PrintWriter(consoleErr, true));
      return new Run(status, captured.toString(StandardCharsets.UTF_8) + consoleOut);
    } finally {
      System.setOut(originalOut);
      System.setIn(originalIn);
    }
  }

  private static Path script(Path directory, String name, String source) throws IOException {
    Path file = directory.resolve(name);
    Files.write(file, source.getBytes(StandardCharsets.UTF_8));
    return file;
  }

  /**
   * Parallel kernels are separate processes of this interpreter: two jobs sent to two kernels run
   * in two other processes, and a kernel knows only what it is sent.
   */
  @Test
  public void parallelKernelsAreSeparateProcesses(@TempDir Path directory) throws IOException {
    Path file = script(directory, "kernels.wls", String.join("\n", //
        "k = LaunchKernels[2];", //
        "Print[Length[k], \" \", Length[Kernels[]]];", //
        "ids = WaitAll[{ParallelSubmit[$ProcessID], ParallelSubmit[$ProcessID]}];", //
        "Print[Length[Union[ids]], \" \", MemberQ[ids, $ProcessID]];", //
        "Print[WaitAll[ParallelSubmit[Expand[(v + 2)^2]]]];", //
        "w = 7; Print[WaitAll[ParallelSubmit[{w}, w^2]]];", //
        "Print[Length[CloseKernels[]], \" \", Length[Kernels[]]];", //
        ""));
    Run result = run("-script", file.toString());
    assertEquals(0, result.status, result.out);
    assertEquals("2 2\n2 False\n4+4*v+v^2\n49\n2 0", result.out.trim());
  }

  /** Abort[] ends a script with $Aborted; an abort inside AbortProtect waits for its end. */
  @Test
  public void abortEndsTheScript(@TempDir Path directory) throws IOException {
    Path file = script(directory, "abort.wls", String.join("\n", //
        "Print[\"first\"];", //
        "AbortProtect[Abort[]; Print[\"protected\"]];", //
        "Print[\"never\"];", //
        ""));
    Run result = run("-script", file.toString());
    assertEquals(0, result.status, result.out);
    assertEquals("first\nprotected\n$Aborted", result.out.trim());
  }

  @Test
  public void exitEndsTheProcessWithItsCode() {
    assertEquals(3, run("-code", "Exit[3]").status);
    assertEquals(0, run("-code", "Exit[]").status);
  }

  @Test
  public void exitInsideAScriptStopsIt(@TempDir Path directory) throws IOException {
    Path file = script(directory, "exit.wls", "Print[\"before\"];\nExit[4];\nPrint[\"after\"];\n");
    Run result = run("-file", file.toString());
    assertEquals(4, result.status);
    assertTrue(result.out.contains("before"), result.out);
    assertFalse(result.out.contains("after"), result.out);
  }

  @Test
  public void aBareFileArgumentIsTheScript(@TempDir Path directory) throws IOException {
    Path file =
        script(directory, "args.wls", "#!/usr/bin/env symjascript\nPrint[$ScriptCommandLine];\n");
    Run result = run(file.toString(), "2026", "--verbose");
    assertEquals(0, result.status);
    // the script name first, then its own arguments - never the interpreter's options
    assertEquals("{" + file + ",2026,--verbose}", result.out.trim());
  }

  @Test
  public void scriptIsAnotherSpellingOfFile(@TempDir Path directory) throws IOException {
    Path file = script(directory, "name.wls", "Print[First[$ScriptCommandLine]];\n");
    assertEquals(file.toString(), run("-script", file.toString()).out.trim());
  }

  @Test
  public void aProgramCanArriveOnStdin() {
    Run result = runWithStdin("Print[2 + 2];\nExit[5];\n");
    assertEquals(5, result.status);
    assertTrue(result.out.contains("4"), result.out);
  }

  @Test
  public void aScriptSeesTheWolframLanguageVersion(@TempDir Path directory) throws IOException {
    Path file = script(directory, "version.wls", "Print[$VersionNumber];\n");
    // A script gates its features on $VersionNumber, so in a script it names the WMA version Symja
    // follows...
    assertEquals("14.1", run("-file", file.toString()).out.trim());
    // ...while -code is Symja talking to its own user, and reports Symja's version
    assertFalse(run("-code", "Print[$VersionNumber]").out.trim().equals("14.1"));
  }

  @Test
  public void versionNamesSymjaInEveryMode() {
    // this is how a script tells which kernel it is really talking to
    assertEquals("True", run("-code", "Print[StringStartsQ[$Version, \"Symja\"]]").out.trim());
  }

  @Test
  public void commandLineStartsWithSomethingRunnable() {
    // First[$CommandLine] is how a script starts a second kernel, so it has to be a command
    String first = run("-code", "Print[First[$CommandLine]]").out.trim();
    assertFalse(first.isEmpty());
    assertTrue(new java.io.File(first).isFile(), first);
  }

  @Test
  public void aScriptPrintsNothingByItself(@TempDir Path directory) throws IOException {
    Path file = script(directory, "quiet.wls", "2 + 2\n");
    assertEquals("", run("-file", file.toString()).out.trim());
    // ...unless it is asked for
    assertEquals("4", run("-print", "-file", file.toString()).out.trim());
  }

  // ---- argument order: wolframscript parses its own options after the script too ----

  @Test
  public void anOptionAfterTheScriptIsStillAnOption(@TempDir Path directory) throws IOException {
    Path file = script(directory, "late.wls", "Print[$ScriptCommandLine];\n2 + 2\n");
    Run result = run("-file", file.toString(), "-print");
    assertEquals(0, result.status);
    // -print was taken by symjascript, so the last result is printed and the script never sees it
    assertEquals("{" + file + "}\n4", result.out.trim().replace("\r", ""));
  }

  @Test
  public void whatSymjascriptDoesNotKnowReachesTheScript(@TempDir Path directory)
      throws IOException {
    Path file = script(directory, "args2.wls", "Print[$ScriptCommandLine];\n");
    assertEquals("{" + file + ",2026,--verbose,x}",
        run("-f", file.toString(), "2026", "--verbose", "x").out.trim());
  }

  @Test
  public void doubleDashHandsTheRestToTheScript(@TempDir Path directory) throws IOException {
    Path file = script(directory, "dash.wls", "Print[$ScriptCommandLine];\n2 + 2\n");
    Run result = run("-f", file.toString(), "--", "-print", "all");
    // after --, -print is the script's argument, not an instruction to print
    assertEquals("{" + file + ",-print,all}", result.out.trim());
  }

  @Test
  public void wstpAfterTheScriptIsTheScriptsArgument(@TempDir Path directory) throws IOException {
    Path file = script(directory, "kernel.wls", "Print[$ScriptCommandLine];\n");
    // before the script -wstp starts a kernel link; after it, it is only an argument
    assertEquals("{" + file + ",-wstp}", run("-f", file.toString(), "-wstp").out.trim());
    assertEquals("{" + file + ",-mathlink}", run(file.toString(), "-mathlink").out.trim());
  }

  // ---- exit status follows wolframscript: 0 unless Exit[n] ----

  @Test
  public void aSyntaxErrorInAScriptStillExitsZero(@TempDir Path directory) throws IOException {
    Path file = script(directory, "broken.wls", "Print[\"x\"];\n1 + ;\n");
    // wolframscript and mathicsscript both end with 0 here; only Exit[n] sets a status
    assertEquals(0, run("-file", file.toString()).status);
  }

  // ---- -timeout seconds [value] ----

  @Test
  public void anExpiredTimeoutPrintsTimedOut() {
    assertTrue(run("-timeout", "1", "-code", "Pause[3]; 1").out.contains("$TimedOut"));
  }

  @Test
  public void theTimeoutValueReplacesTheResult() {
    assertEquals("7", run("-timeout", "1", "7", "-code", "Pause[3]; 1").out.trim());
  }

  @Test
  public void abortIsNotATimeout() {
    // a real Abort[] must still read $Aborted, not the timeout value
    assertEquals("$Aborted", run("-timeout", "5", "-code", "Abort[]").out.trim());
  }

  @Test
  public void exitStillEndsTheProcessUnderATimeout(@TempDir Path directory) throws IOException {
    // the evaluation runs on another thread; Exit[n] must still come back as the status
    assertEquals(6, run("-timeout", "5", "-code", "Exit[6]").status);
    Path file = script(directory, "exit2.wls", "Exit[7];\n");
    assertEquals(7, run("-timeout", "5", "-file", file.toString()).status);
  }

  @Test
  public void aTimeoutLimitsEachStatementOfAScript(@TempDir Path directory) throws IOException {
    Path file = script(directory, "slow.wls", "Pause[3]\nPrint[\"after\"];\n");
    Run result = run("-timeout", "1", "-print", "all", "-file", file.toString());
    // the slow statement gives $TimedOut, and the script carries on with the next one
    assertTrue(result.out.contains("$TimedOut"), result.out);
    assertTrue(result.out.contains("after"), result.out);
  }

  // ---- -linewise ----

  @Test
  public void linewiseBindsScriptInputString() {
    Run result =
        runWithStdin("ab\ncd\n", "-code", "StringReverse[$ScriptInputString]", "-linewise");
    assertEquals("ba\ndc", result.out.trim().replace("\r", ""));
  }

  @Test
  public void linewiseKeepsScriptLineAsAnAlias() {
    Run result = runWithStdin("x\n", "-code", "$ScriptLine == $ScriptInputString", "-linewise");
    assertEquals("True", result.out.trim());
  }

  @Test
  public void scriptInputStringIsNoneWithoutLinewise() {
    // as outside wolframscript; a previous -linewise run in this JVM must not leak its last line
    runWithStdin("leak\n", "-code", "$ScriptInputString", "-linewise");
    assertEquals("None", run("-code", "$ScriptInputString").out.trim());
  }

  @Test
  public void aBareScriptMayFollowOptions(@TempDir Path directory) throws IOException {
    Path file = script(directory, "late2.wls", "2 + 2\n");
    assertEquals("4", run("-print", "all", file.toString()).out.trim());
  }

  /** Dataset and its queries, and reading a CSV file, live in matheclipse-dataset. */
  @Test
  public void datasetQueriesAndCsvFiles(@TempDir Path directory) throws IOException {
    Path csv = script(directory, "towns.csv", "town,height\nAlm,1210\nSee,430\n");
    Path file = script(directory, "dataset.wls", String.join("\n", //
        "ds = Dataset[{<|\"town\"->\"Alm\",\"height\"->1210|>,<|\"town\"->\"See\",\"height\"->430|>}];", //
        "Print[ds[Total, \"height\"]];", //
        "Print[Normal[ds[All, \"town\"]]];", //
        "rows = Import[\"" + csv.toString().replace("\\", "/") + "\", \"CSV\"];", //
        "Print[Head[rows]];", //
        ""));
    Run result = run("-script", file.toString());
    assertEquals(0, result.status, result.out);
    assertEquals("1640\n{Alm,See}\nDataset", result.out.trim());
  }

  /** <code>-format CSV</code> writes the rows of a dataset under its column names. */
  @Test
  public void csvFormat() {
    Run result =
        run("-code", "Dataset[{<|\"a\"->1,\"b\"->2|>,<|\"a\"->3,\"b\"->4|>}]", "-format", "CSV");
    assertEquals(0, result.status, result.out);
    assertEquals("a,b\n1,2\n3,4", result.out.trim());
  }
}
