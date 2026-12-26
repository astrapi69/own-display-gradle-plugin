/**
 * The MIT License
 *
 * Copyright (C) 2026 Asterios Raptis
 *
 * Permission is hereby granted, free of charge, to any person obtaining
 * a copy of this software and associated documentation files (the
 * "Software"), to deal in the Software without restriction, including
 * without limitation the rights to use, copy, modify, merge, publish,
 * distribute, sublicense, and/or sell copies of the Software, and to
 * permit persons to whom the Software is furnished to do so, subject to
 * the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
 * EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
 * MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE
 * LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION
 * OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION
 * WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package io.github.astrapi69.own.display;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Drives {@code e2e-harness.sh} through its own command line and asks one question: which display
 * does the command it starts get (mystic-crypt-ui#504).
 * <p>
 * The harness used to run the suite on whatever {@code DISPLAY} it inherited. On a desktop session
 * that is the person's own screen, and the robot clicked and typed there. It now starts an Xvfb of
 * its own unless the caller opts in to the current display with {@code E2E_USE_CURRENT_DISPLAY=1}.
 * <p>
 * <b>This test never starts a user interface.</b> The harness is pointed at a stub through
 * {@code E2E_RUN_COMMAND}, which only writes down the {@code DISPLAY} it was given, and the harness
 * runs in an empty directory that holds no {@code ./gradlew}. So the test stays harmless when
 * somebody runs it on a real desktop with {@code DISPLAY=:0}, and when the harness under test is
 * wrong.
 */
class HarnessDisplayTest
{

	private static final File HARNESS = new File(
		"src/main/resources/io/github/astrapi69/own/display/e2e-harness.sh").getAbsoluteFile();

	/** The command the build runs under the harness to borrow its display (mystic-crypt-ui#505) */
	private static final File HOLD = new File(
		"src/main/resources/io/github/astrapi69/own/display/hold-display.sh").getAbsoluteFile();

	/** The line the hold command reports the display on */
	private static final String HANDED_OUT = "E2E_DISPLAY=";

	/** What the harness prints for each process it starts, so the test can check they are gone */
	private static final Pattern STARTED = Pattern
		.compile("started (Xvfb|fluxbox|the focus keeper) \\(pid (\\d+)\\)");

	/** The display the harness reports for the Xvfb it started */
	private static final Pattern OWN_DISPLAY = Pattern
		.compile("started Xvfb \\(pid \\d+\\) on (:\\d+)");

	/** The pid and the display of the Xvfb the harness started */
	private static final Pattern OWN_XVFB = Pattern
		.compile("started Xvfb \\(pid (\\d+)\\) on (:\\d+)");

	/** What the harness prints once the kernel has named the listener on a display's socket */
	private static final Pattern SOCKET_OWNER = Pattern
		.compile("the socket of (:\\d+) belongs to pid (\\d+)");

	/** The test JVM the harness names when it stops a run */
	private static final Pattern STOPPED_JVM = Pattern.compile("test JVM pid (\\d+)");

	/** The process name a Gradle test JVM carries on its command line */
	private static final String TEST_JVM = "Gradle Test Executor 1";

	/** The exit code of a run the harness stopped because a test JVM was on another display */
	private static final int STOPPED = 96;

	@Test
	@DisplayName("with DISPLAY=:0 and no opt-in, the command runs on the harness's own display, not on :0")
	void anInheritedDesktopDisplayIsNotUsed(@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory, Map.of("DISPLAY", ":0"), 0);

		assertEquals(0, run.exit(), run.output());
		assertEquals(ownDisplayOf(run), run.displaySeen(),
			"the command runs on the Xvfb the harness started, whatever :0 is: " + run.output());
	}

	@Test
	@DisplayName("an inherited display that is really there is not used without the opt-in")
	void anInheritedDisplayThatAnswersIsNotUsed(@TempDir File directory) throws Exception
	{
		Process inherited = startXvfb(directory);
		try
		{
			String display = ":"
				+ awaitDisplayNumber(new File(directory, "test-display-number"), inherited);

			Run run = runHarness(directory, Map.of("DISPLAY", display), 0);

			assertEquals(0, run.exit(), run.output());
			assertNotEquals(display, run.displaySeen(), run.output());
			assertEquals(ownDisplayOf(run), run.displaySeen(), run.output());
			assertEverythingItStartedIsGone(run);
		}
		finally
		{
			inherited.destroy();
			inherited.waitFor(10, TimeUnit.SECONDS);
		}
	}

	@Test
	@DisplayName("without any DISPLAY, the harness starts its own display instead of refusing")
	void noDisplayAtAllIsNotAnError(@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory, Map.of(), 0);

		assertEquals(0, run.exit(), run.output());
		assertEquals(ownDisplayOf(run), run.displaySeen(), run.output());
	}

	@Test
	@DisplayName("E2E_USE_CURRENT_DISPLAY=1 runs the command on exactly the display that was inherited")
	void theOptInUsesTheInheritedDisplay(@TempDir File directory) throws Exception
	{
		Process ownXvfb = null;
		try
		{
			ownXvfb = startXvfb(directory);
			String display = ":"
				+ awaitDisplayNumber(new File(directory, "test-display-number"), ownXvfb);

			Run run = runHarness(directory,
				Map.of("DISPLAY", display, "E2E_USE_CURRENT_DISPLAY", "1"), 0);

			assertEquals(0, run.exit(), run.output());
			assertEquals(display, run.displaySeen(), run.output());
			assertFalse(run.output().contains("started Xvfb"),
				"with the opt-in the harness starts no display of its own: " + run.output());
			assertFalse(run.output().contains("the focus keeper"),
				"on a display somebody has, the focus is theirs: " + run.output());
			assertEverythingItStartedIsGone(run);
		}
		finally
		{
			if (ownXvfb != null)
			{
				ownXvfb.destroy();
				ownXvfb.waitFor(10, TimeUnit.SECONDS);
			}
		}
	}

	@Test
	@DisplayName("the command is told that its display is one it may use, so a build under the harness starts no second one")
	void theCommandIsToldItsDisplayIsSettled(@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory, Map.of("DISPLAY", ":0"), 0);

		assertEquals(0, run.exit(), run.output());
		assertEquals("1", run.optInSeen(), run.output());
		assertEquals(ownDisplayOf(run), run.displaySeen(), run.output());
	}

	@Test
	@DisplayName("the hold command hands the build the harness's display and keeps it until its input ends")
	@Timeout(90)
	void theHoldCommandHandsOutTheOwnDisplayUntilItsInputEnds(@TempDir File directory)
		throws Exception
	{
		Run run = holdUntilTheInputEnds(directory, Map.of());

		assertEquals(0, run.exit(), run.output());
		assertNotEquals(":0", run.displaySeen(), run.output());
		assertEquals(ownDisplayOf(run), run.displaySeen(), run.output());
		assertEverythingItStartedIsGone(run);
	}

	@Test
	@DisplayName("after a first attempt the window manager could not reach, the hold command hands out the display of the attempt that succeeded (#17)")
	@Timeout(90)
	void theHoldCommandAfterARetry_handsOutTheDisplayOfTheLastAttempt(@TempDir File directory)
		throws Exception
	{
		Run run = holdUntilTheInputEnds(directory,
			Map.of("PATH", fluxboxRefusedOnce(directory) + ":" + System.getenv("PATH")));

		assertEquals(0, run.exit(), run.output());
		assertEquals(2, OWN_DISPLAY.matcher(run.output()).results().count(),
			"the first attempt failed and a second one started: " + run.output());
		assertEquals(ownDisplayOf(run), run.displaySeen(), run.output());
		assertEverythingItStartedIsGone(run);
	}

	@Test
	@DisplayName("a failing command keeps its exit code, and the harness's Xvfb and window manager are gone afterwards")
	void afterAFailingCommandEverythingItStartedIsGone(@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory, Map.of("DISPLAY", ":0"), 7);

		assertEquals(7, run.exit(), "the command's exit code comes through: " + run.output());
		assertTrue(run.output().contains("started Xvfb"), run.output());
		assertTrue(run.output().contains("started fluxbox"), run.output());
		assertEverythingItStartedIsGone(run);
	}

	@Test
	@DisplayName("after a passing command the harness's Xvfb and window manager are gone as well")
	void afterAPassingCommandEverythingItStartedIsGone(@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory, Map.of(), 0);

		assertEquals(0, run.exit(), run.output());
		assertEverythingItStartedIsGone(run);
	}

	@Test
	@DisplayName("every window that opens gets the focus, also when the window manager's own request came too late, and a minimised one stays minimised (mystic-crypt-ui#962)")
	void everyWindowThatOpens_getsTheFocus(@TempDir File directory) throws Exception
	{
		File seen = new File(directory, "windows-seen");

		Run run = runHarness(directory, Map.of("DISPLAY", ":0"),
			showWindows(directory, WindowsWithoutTheFocus.class, seen));

		assertEquals(0, run.exit(), run.output());
		assertEquals(List.of("active: 12 of 12", "came back: false"),
			Files.readAllLines(seen.toPath()), run.output());
		assertEverythingItStartedIsGone(run);
	}

	@Test
	@DisplayName("a dialog that opens over an active window gets the keyboard (mystic-crypt-ui#962)")
	void aDialogOverAnActiveWindow_getsTheKeyboard(@TempDir File directory) throws Exception
	{
		File seen = new File(directory, "dialogs-seen");

		Run run = runHarness(directory, Map.of("DISPLAY", ":0"),
			showWindows(directory, DialogsOverAnActiveWindow.class, seen));

		assertEquals(0, run.exit(), run.output());
		assertEquals(List.of("active: 12 of 12"), Files.readAllLines(seen.toPath()), run.output());
		assertEverythingItStartedIsGone(run);
	}

	/** A command that runs a program with windows on the display the harness gives it */
	private static File showWindows(File directory, Class<?> program, File seen) throws IOException
	{
		File command = new File(directory, "show-windows.sh");
		Files.writeString(command.toPath(),
			"""
				#!/usr/bin/env bash
				exec '%s' --enable-native-access=ALL-UNNAMED -cp '%s' '%s' '%s'
				""".formatted(new File(System.getProperty("java.home"), "bin/java"),
				new File("build/classes/java/test").getAbsolutePath(), program.getName(),
				seen.getAbsolutePath()),
			StandardCharsets.UTF_8);
		assertTrue(command.setExecutable(true));
		return command;
	}

	@Test
	@DisplayName("a window manager that cannot reach the new display makes the harness start again on another one, and the first Xvfb is gone (mystic-crypt-ui#528)")
	void aDisplayTheWindowManagerCannotReach_isReplacedByAnother(@TempDir File directory)
		throws Exception
	{
		Run run = runHarness(directory, Map.of("DISPLAY", ":0", "PATH",
			fluxboxRefusedOnce(directory) + ":" + System.getenv("PATH")), 0);

		assertEquals(0, run.exit(), "the command ran after all: " + run.output());
		List<String> displays = OWN_DISPLAY.matcher(run.output()).results()
			.map(started -> started.group(1)).toList();
		assertEquals(2, displays.size(),
			"two displays started, one after the other: " + run.output());
		assertNotEquals(displays.get(0), displays.get(1), run.output());
		assertEquals(displays.get(1), run.displaySeen(), "the command runs on the second one");
		assertTrue(run.output().contains("Couldn't connect to XServer"),
			"the reason of the failed start is in the output: " + run.output());
		assertEverythingItStartedIsGone(run);
	}

	@Test
	@DisplayName("the display stays as it is when its last client leaves: Xvfb does not start over, so nothing of it is gone when the window manager connects (#30)")
	void theDisplay_staysAsItIs_whenItsLastClientLeaves(@TempDir File directory) throws Exception
	{
		File left = new File(directory, "property-left");

		Run run = runHarness(directory, Map.of("DISPLAY", ":0", "PATH",
			fluxboxAfterTheLastClientLeft(directory, left) + ":" + System.getenv("PATH")), 0);

		assertEquals(0, run.exit(), run.output());
		assertEquals("_LEFT_BEHIND(CARDINAL) = 1", Files.readString(left.toPath()).strip(),
			"what a client wrote is still there after no client was connected: " + run.output());
		assertEverythingItStartedIsGone(run);
	}

	@Test
	@DisplayName("the harness's display number comes from 100 to 999, not the lowest free one another build has just given up (mystic-crypt-ui#528)")
	void theDisplayNumber_isNotTheLowestFreeOne(@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory, Map.of("DISPLAY", ":0"), 0);

		assertEquals(0, run.exit(), run.output());
		int number = Integer.parseInt(ownDisplayOf(run).substring(1));
		assertTrue(number >= 100 && number <= 999, "display :" + number + ": " + run.output());
	}

	@Test
	@DisplayName("when the harness ends, its display's lock file and socket are gone, so the number is free again (mystic-crypt-ui#528)")
	void afterTheHarness_theDisplaysLockAndSocketAreGone(@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory, Map.of("DISPLAY", ":0"), 0);

		assertEquals(0, run.exit(), run.output());
		String number = ownDisplayOf(run).substring(1);
		assertFalse(new File("/tmp/.X" + number + "-lock").exists(), "lock file of :" + number);
		assertFalse(new File("/tmp/.X11-unix/X" + number).exists(), "socket of :" + number);
	}

	@Test
	@DisplayName("the harness's display is its own by the kernel's account: the socket's listener is the Xvfb it started (mystic-crypt-ui#597)")
	void theOwnDisplaysSocket_belongsToTheXvfbTheHarnessStarted(@TempDir File directory)
		throws Exception
	{
		Run run = runHarness(directory, Map.of("DISPLAY", ":0"), 0);

		assertEquals(0, run.exit(), run.output());
		Matcher started = OWN_XVFB.matcher(run.output());
		assertTrue(started.find(), "the harness reports the Xvfb it started: " + run.output());
		Matcher owner = SOCKET_OWNER.matcher(run.output());
		assertTrue(owner.find(), "the harness names the socket's listener: " + run.output());
		assertEquals(started.group(2), owner.group(1), run.output());
		assertEquals(started.group(1), owner.group(2), run.output());
	}

	@Test
	@DisplayName("a display whose socket another server listens on is refused, whatever its lock file says, and nothing runs (mystic-crypt-ui#597)")
	void aDisplayWhoseSocketAnotherServerListensOn_isRefused(@TempDir File directory)
		throws Exception
	{
		File bin = new File(directory, "bin");
		assertTrue(bin.mkdir());
		File ss = new File(bin, "ss");
		// what the kernel says about :0 and :1 on a Wayland desktop (mystic-crypt-ui#597), said
		// here about every
		// display: Xwayland listens on its socket
		Files.writeString(ss.toPath(),
			"""
				#!/usr/bin/env bash
				for socket in /tmp/.X11-unix/X*; do
				  printf 'u_str LISTEN 0 1 %s 1 * 0 users:(("Xwayland",pid=%s,fd=5))\\n' "$socket" "$FOREIGN_LISTENER"
				done
				""",
			StandardCharsets.UTF_8);
		assertTrue(ss.setExecutable(true));
		String foreign = String.valueOf(ProcessHandle.current().pid());

		Run run = runHarness(directory, Map.of("DISPLAY", ":0", "FOREIGN_LISTENER", foreign, "PATH",
			bin.getAbsolutePath() + ":" + System.getenv("PATH")), 0);

		assertNotEquals(0, run.exit(), run.output());
		assertEquals("<the command never ran>", run.displaySeen(), run.output());
		assertTrue(run.output().contains("belongs to pid " + foreign), run.output());
		assertEverythingItStartedIsGone(run);
	}

	@Test
	@DisplayName("under another harness, an inherited display that is not that harness's Xvfb is refused, as Xwayland's :1 would be (mystic-crypt-ui#597)")
	void underAnotherHarness_aDisplayThatIsNotItsXvfb_isRefused(@TempDir File directory)
		throws Exception
	{
		File outerDirectory = new File(directory, "outer");
		File otherDirectory = new File(directory, "other");
		assertTrue(outerDirectory.mkdir() && otherDirectory.mkdir());
		Process outer = startXvfb(outerDirectory);
		Process other = startXvfb(otherDirectory);
		try
		{
			awaitDisplayNumber(new File(outerDirectory, "test-display-number"), outer);
			String otherDisplay = ":"
				+ awaitDisplayNumber(new File(otherDirectory, "test-display-number"), other);

			Run run = runHarness(directory,
				Map.of("DISPLAY", otherDisplay, "E2E_USE_CURRENT_DISPLAY", "1",
					"E2E_HARNESS_XVFB_PID", String.valueOf(outer.pid())),
				0);

			assertNotEquals(0, run.exit(), run.output());
			assertEquals("<the command never ran>", run.displaySeen(), run.output());
			assertTrue(run.output().contains("belongs to pid " + other.pid()), run.output());
		}
		finally
		{
			stop(outer);
			stop(other);
		}
	}

	@Test
	@DisplayName("under another harness, that harness's own Xvfb is used, once its socket says so (mystic-crypt-ui#597)")
	void underAnotherHarness_itsXvfbIsUsed(@TempDir File directory) throws Exception
	{
		Process outer = startXvfb(directory);
		try
		{
			String display = ":"
				+ awaitDisplayNumber(new File(directory, "test-display-number"), outer);

			Run run = runHarness(directory, Map.of("DISPLAY", display, "E2E_USE_CURRENT_DISPLAY",
				"1", "E2E_HARNESS_XVFB_PID", String.valueOf(outer.pid())), 0);

			assertEquals(0, run.exit(), run.output());
			assertEquals(display, run.displaySeen(), run.output());
			assertTrue(run.output().contains(
				"the socket of " + display + " belongs to pid " + outer.pid()), run.output());
			assertFalse(run.output().contains("started Xvfb"), run.output());
		}
		finally
		{
			stop(outer);
		}
	}

	/** Test JVMs the harness has to stop: each would reach a display that is not the harness's */
	static Stream<Arguments> testJvmsOffTheHarnessDisplay()
	{
		return Stream.of(Arguments.argumentSet("on the desktop's display", "DISPLAY=:0", ""),
			Arguments.argumentSet("on a display other than the harness's", "DISPLAY=:1", ""),
			Arguments.argumentSet("without DISPLAY and not headless, so AWT falls back to :0",
				"-u DISPLAY", ""),
			Arguments.argumentSet("without DISPLAY, headless on the command line but overridden",
				"-u DISPLAY _JAVA_OPTIONS=-Djava.awt.headless=false", "-Djava.awt.headless=true"));
	}

	@ParameterizedTest
	@MethodSource("testJvmsOffTheHarnessDisplay")
	@DisplayName("a test JVM off the harness's display is stopped, and the run with it (mystic-crypt-ui#597)")
	void aTestJvmOffTheHarnessDisplay_stopsTheRun(String environment, String options,
		@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory,
			Map.of("FAKE_JVM_ENVIRONMENT", environment, "FAKE_JVM_OPTIONS", options),
			fakeGradlew(directory));

		assertEquals(STOPPED, run.exit(), run.output());
		assertFalse(new File(directory, "finished").exists(),
			"the build was stopped before its test JVM finished: " + run.output());
		Matcher stopped = STOPPED_JVM.matcher(run.output());
		assertTrue(stopped.find(), "the harness names the test JVM it stopped: " + run.output());
		assertFalse(processIsAlive(Long.parseLong(stopped.group(1))), run.output());
		assertEverythingItStartedIsGone(run);
	}

	@Test
	@DisplayName("a test JVM on the harness's display runs to its end, and the harness says it watched it (mystic-crypt-ui#597)")
	void aTestJvmOnTheHarnessDisplay_runsToItsEnd(@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory, Map.of("FAKE_JVM_ENVIRONMENT", "", "FAKE_JVM_OPTIONS", ""),
			fakeGradlew(directory));

		assertEquals(0, run.exit(), run.output());
		assertTrue(new File(directory, "finished").exists(), run.output());
		assertTrue(
			run.output().matches("(?s).*test JVM pid \\d+ runs on " + ownDisplayOf(run) + "\\b.*"),
			run.output());
	}

	@Test
	@DisplayName("a test JVM that is headless on its command line runs without DISPLAY (mystic-crypt-ui#597)")
	void aHeadlessTestJvm_runsWithoutDisplay(@TempDir File directory) throws Exception
	{
		Run run = runHarness(directory, Map.of("FAKE_JVM_ENVIRONMENT", "-u DISPLAY",
			"FAKE_JVM_OPTIONS", "-Djava.awt.headless=true"), fakeGradlew(directory));

		assertEquals(0, run.exit(), run.output());
		assertTrue(new File(directory, "finished").exists(), run.output());
		assertTrue(run.output().matches("(?s).*test JVM pid \\d+ runs headless.*"), run.output());
	}

	@Test
	@DisplayName("in a build, a test JVM the Gradle process starts beside the harness is watched as well, and one on :0 stops the run (mystic-crypt-ui#597)")
	@Timeout(90)
	void inABuild_aTestJvmBesideTheHarnessOnTheDesktopDisplay_stopsTheRun(@TempDir File directory)
		throws Exception
	{
		// this JVM plays the Gradle process: own-display.gradle starts the harness as a child of
		// the
		// build, and the build starts its test JVMs beside it
		Process harness = startHoldingHarness(directory);
		Process testJvm = null;
		try
		{
			BufferedReader output = new BufferedReader(
				new InputStreamReader(harness.getInputStream(), StandardCharsets.UTF_8));
			StringBuilder transcript = new StringBuilder();
			readUntilHandedOut(output, transcript);
			testJvm = startTestJvmOnTheDesktopDisplay();

			assertTrue(harness.waitFor(30, TimeUnit.SECONDS),
				"the harness stops the run: " + transcript);
			transcript.append(
				new String(harness.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
			Run run = new Run(harness.exitValue(), "", "", transcript.toString());

			assertEquals(STOPPED, run.exit(), run.output());
			assertTrue(testJvm.waitFor(10, TimeUnit.SECONDS),
				"the test JVM on :0 was stopped: " + run.output());
			assertTrue(run.output().contains("test JVM pid " + testJvm.pid()), run.output());
			assertTrue(run.output().contains("DISPLAY=:0"), run.output());
			assertEverythingItStartedIsGone(run);
		}
		finally
		{
			harness.destroyForcibly();
			if (testJvm != null)
			{
				testJvm.destroyForcibly();
			}
		}
	}

	@Test
	@DisplayName("the reason a run was stopped is in the harness's output before the test JVM is gone, so the build's next test task finds it (mystic-crypt-ui#600)")
	@Timeout(90)
	void theStopReason_isInTheOutputBeforeTheTestJvmIsGone(@TempDir File directory) throws Exception
	{
		// the build reads the harness's output from a file, as own-display.gradle does, and asks
		// for
		// the display again the moment it sees its test JVM end
		File log = new File(directory, "harness.log");
		Process harness = holdingHarness(directory).redirectErrorStream(true).redirectOutput(log)
			.start();
		Process testJvm = null;
		try
		{
			awaitHandedOut(log, harness);
			testJvm = startTestJvmOnTheDesktopDisplay();
			assertTrue(testJvm.waitFor(30, TimeUnit.SECONDS),
				"the test JVM on :0 was stopped: " + Files.readString(log.toPath()));
			String atThatMoment = Files.readString(log.toPath(), StandardCharsets.UTF_8);

			assertTrue(atThatMoment.contains("stopped the run: test JVM pid " + testJvm.pid()),
				"the reason is there when the test JVM is gone: " + atThatMoment);
			assertTrue(harness.waitFor(30, TimeUnit.SECONDS), atThatMoment);
			assertEquals(STOPPED, harness.exitValue(), Files.readString(log.toPath()));
		}
		finally
		{
			harness.destroyForcibly();
			if (testJvm != null)
			{
				testJvm.destroyForcibly();
			}
		}
	}

	/** A test JVM that only sleeps, started by this JVM, which plays the build, on :0 */
	private static Process startTestJvmOnTheDesktopDisplay() throws IOException
	{
		ProcessBuilder fake = new ProcessBuilder("sh", "-c", "sleep 30; true", TEST_JVM)
			.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
		fake.environment().put("DISPLAY", ":0");
		return fake.start();
	}

	/** Waits until the harness's output file names the display it handed out */
	private static void awaitHandedOut(File log, Process harness) throws Exception
	{
		for (int attempt = 0; attempt < 600; attempt++)
		{
			if (log.exists()
				&& Files.readString(log.toPath(), StandardCharsets.UTF_8).contains(HANDED_OUT))
			{
				return;
			}
			if (!harness.isAlive())
			{
				throw new IllegalStateException("the harness ended without handing out a display: "
					+ Files.readString(log.toPath(), StandardCharsets.UTF_8));
			}
			Thread.sleep(100);
		}
		throw new IllegalStateException("the harness handed out no display within 60s");
	}

	/**
	 * A stand-in for {@code ./gradlew}: it starts one test JVM, which only sleeps and never opens a
	 * window, with the environment and the options the case gives it, and leaves a file behind when
	 * that JVM has finished on its own
	 */
	private static File fakeGradlew(File directory) throws IOException
	{
		File fake = new File(directory, "fake-gradlew");
		Files.writeString(fake.toPath(), """
			#!/usr/bin/env bash
			env $FAKE_JVM_ENVIRONMENT sh -c 'sleep 3; true' $FAKE_JVM_OPTIONS '%s'
			touch '%s'
			""".formatted(TEST_JVM, new File(directory, "finished").getAbsolutePath()),
			StandardCharsets.UTF_8);
		assertTrue(fake.setExecutable(true));
		return fake;
	}

	/** The harness the way own-display.gradle starts it: holding its display for a build */
	private static Process startHoldingHarness(File directory) throws IOException
	{
		return startHoldingHarness(directory, Map.of());
	}

	private static Process startHoldingHarness(File directory, Map<String, String> environment)
		throws IOException
	{
		ProcessBuilder builder = holdingHarness(directory);
		builder.environment().putAll(environment);
		return builder.redirectErrorStream(true).start();
	}

	/**
	 * Starts the harness in hold mode, reads the display it hands out, checks that the display is
	 * held while the input is open, ends the input and returns the run, the handed-out display as
	 * the display seen
	 */
	private static Run holdUntilTheInputEnds(File directory, Map<String, String> environment)
		throws Exception
	{
		Process harness = startHoldingHarness(directory, environment);
		try
		{
			BufferedReader output = new BufferedReader(
				new InputStreamReader(harness.getInputStream(), StandardCharsets.UTF_8));
			StringBuilder transcript = new StringBuilder();
			String handedOut = readUntilHandedOut(output, transcript);
			Thread.sleep(1000);

			assertTrue(harness.isAlive(),
				"the display is held while the input is open: " + transcript);

			harness.getOutputStream().close();
			assertTrue(harness.waitFor(30, TimeUnit.SECONDS),
				"the harness ends once the input ends: " + transcript);
			transcript.append(
				new String(harness.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
			return new Run(harness.exitValue(), handedOut, "", transcript.toString());
		}
		finally
		{
			harness.destroyForcibly();
		}
	}

	/**
	 * A directory to put first on the PATH, holding a fluxbox that says what CI saw three times
	 * (mystic-crypt-ui#528), that it cannot connect to the display the harness has just started, on
	 * its first call, and is the real fluxbox afterwards
	 */
	private static String fluxboxRefusedOnce(File directory) throws IOException
	{
		File bin = new File(directory, "bin");
		assertTrue(bin.mkdir());
		File refusedOnce = new File(directory, "fluxbox-refused-once");
		File stub = new File(bin, "fluxbox");
		Files.writeString(stub.toPath(),
			"#!/usr/bin/env bash\nif [ ! -e '" + refusedOnce.getAbsolutePath() + "' ]; then touch '"
				+ refusedOnce.getAbsolutePath()
				+ "'; echo \"Error: Couldn't connect to XServer$DISPLAY\" >&2; exit 1; fi\nexec '"
				+ realFluxbox() + "' \"$@\"\n",
			StandardCharsets.UTF_8);
		assertTrue(stub.setExecutable(true));
		return bin.getAbsolutePath();
	}

	/**
	 * A directory to put first on the PATH, holding a fluxbox that writes a property to the
	 * display's root window, leaves the display without a client for half a second, writes down
	 * what is left of the property and is the real fluxbox from then on. The display has no other
	 * client at that moment
	 */
	private static String fluxboxAfterTheLastClientLeft(File directory, File left)
		throws IOException
	{
		File bin = new File(directory, "bin");
		assertTrue(bin.mkdir());
		File stub = new File(bin, "fluxbox");
		Files.writeString(stub.toPath(), """
			#!/usr/bin/env bash
			xprop -root -format _LEFT_BEHIND 32c -set _LEFT_BEHIND 1
			sleep 0.5
			xprop -root _LEFT_BEHIND >'%s'
			exec '%s' "$@"
			""".formatted(left.getAbsolutePath(), realFluxbox()), StandardCharsets.UTF_8);
		assertTrue(stub.setExecutable(true));
		return bin.getAbsolutePath();
	}

	/** The harness in hold mode, started from a shell whose DISPLAY is the desktop's */
	private static ProcessBuilder holdingHarness(File directory)
	{
		ProcessBuilder builder = new ProcessBuilder(HARNESS.getPath(), "hold").directory(directory);
		Map<String, String> processEnvironment = builder.environment();
		processEnvironment.remove("E2E_USE_CURRENT_DISPLAY");
		processEnvironment.remove("E2E_HARNESS_XVFB_PID");
		processEnvironment.put("DISPLAY", ":0");
		processEnvironment.put("E2E_RUN_COMMAND", HOLD.getPath());
		processEnvironment.put("TMPDIR", directory.getAbsolutePath());
		return builder;
	}

	private static void stop(Process process) throws InterruptedException
	{
		process.destroy();
		process.waitFor(10, TimeUnit.SECONDS);
	}

	/** The fluxbox on the PATH, which the stub hands over to after its one refusal */
	private static String realFluxbox()
	{
		for (String directory : System.getenv("PATH").split(":"))
		{
			File candidate = new File(directory, "fluxbox");
			if (candidate.canExecute())
			{
				return candidate.getAbsolutePath();
			}
		}
		throw new IllegalStateException("fluxbox is not installed; the harness needs it anyway");
	}

	/**
	 * Runs the harness against a stub that records its {@code DISPLAY} and exits with the given
	 * code, in a directory without {@code ./gradlew}
	 */
	private static Run runHarness(File directory, Map<String, String> environment, int stubExit)
		throws Exception
	{
		File seen = new File(directory, "display-seen");
		File optInSeen = new File(directory, "opt-in-seen");
		File stub = new File(directory, "stub-command.sh");
		Files.writeString(stub.toPath(),
			"#!/usr/bin/env bash\nprintf '%s' \"${DISPLAY:-}\" > '" + seen.getAbsolutePath()
				+ "'\nprintf '%s' \"${E2E_USE_CURRENT_DISPLAY:-}\" > '"
				+ optInSeen.getAbsolutePath() + "'\nexit " + stubExit + "\n",
			StandardCharsets.UTF_8);
		assertTrue(stub.setExecutable(true));
		return runHarness(directory, environment, stub);
	}

	/** Runs the harness with the given command, in a directory without {@code ./gradlew} */
	private static Run runHarness(File directory, Map<String, String> environment, File command)
		throws Exception
	{
		File seen = new File(directory, "display-seen");
		File optInSeen = new File(directory, "opt-in-seen");
		ProcessBuilder builder = new ProcessBuilder(HARNESS.getPath(), "e2eTest")
			.directory(directory).redirectErrorStream(true);
		Map<String, String> processEnvironment = builder.environment();
		processEnvironment.remove("DISPLAY");
		processEnvironment.remove("E2E_USE_CURRENT_DISPLAY");
		processEnvironment.remove("E2E_HARNESS_XVFB_PID");
		processEnvironment.put("E2E_RUN_COMMAND", command.getAbsolutePath());
		processEnvironment.put("TMPDIR", directory.getAbsolutePath());
		processEnvironment.putAll(new HashMap<>(environment));
		Process process = builder.start();
		if (!process.waitFor(60, TimeUnit.SECONDS))
		{
			process.destroyForcibly();
			throw new IllegalStateException("the harness did not finish within 60s");
		}
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		String displaySeen = seen.exists()
			? Files.readString(seen.toPath(), StandardCharsets.UTF_8)
			: "<the command never ran>";
		String optIn = optInSeen.exists()
			? Files.readString(optInSeen.toPath(), StandardCharsets.UTF_8)
			: "<the command never ran>";
		return new Run(process.exitValue(), displaySeen, optIn, output);
	}

	/** Reads the harness's output until the hold command reports the display it was handed */
	private static String readUntilHandedOut(BufferedReader output, StringBuilder transcript)
		throws IOException
	{
		String line;
		while ((line = output.readLine()) != null)
		{
			transcript.append(line).append('\n');
			if (line.startsWith(HANDED_OUT))
			{
				return line.substring(HANDED_OUT.length());
			}
		}
		throw new IllegalStateException(
			"the harness ended without handing out a display: " + transcript);
	}

	/** An Xvfb the test owns, standing for a display the caller already has */
	private static Process startXvfb(File directory) throws IOException
	{
		File numberFile = new File(directory, "test-display-number");
		return new ProcessBuilder("bash", "-c",
			"exec Xvfb -displayfd 3 -noreset -nolisten tcp -screen 0 1280x1024x24 3>\"$0\"",
			numberFile.getAbsolutePath()).redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
	}

	/**
	 * The display of the last Xvfb the harness started: when a first attempt fails, the harness
	 * starts again on another display, and that one is the run's (#17)
	 */
	private static String ownDisplayOf(Run run)
	{
		List<String> displays = OWN_DISPLAY.matcher(run.output()).results()
			.map(started -> started.group(1)).toList();
		assertFalse(displays.isEmpty(), "the harness reports the Xvfb it started: " + run.output());
		return displays.getLast();
	}

	private static void assertEverythingItStartedIsGone(Run run) throws InterruptedException
	{
		Matcher started = STARTED.matcher(run.output());
		while (started.find())
		{
			long pid = Long.parseLong(started.group(2));
			assertFalse(processIsAlive(pid), started.group(1) + " (pid " + pid
				+ ") is still running after the harness ended: " + run.output());
		}
	}

	/** Alive and not a zombie: a process that exited but was not reaped yet counts as gone */
	private static boolean processIsAlive(long pid) throws InterruptedException
	{
		for (int attempt = 0; attempt < 50; attempt++)
		{
			File status = new File("/proc/" + pid + "/status");
			try
			{
				if (!status.exists() || Files.readAllLines(status.toPath()).stream()
					.anyMatch(line -> line.startsWith("State:") && line.contains("Z")))
				{
					return false;
				}
			}
			catch (IOException vanished)
			{
				return false;
			}
			Thread.sleep(100);
		}
		return true;
	}

	private static String awaitDisplayNumber(File numberFile, Process xvfb) throws Exception
	{
		for (int attempt = 0; attempt < 100; attempt++)
		{
			if (numberFile.exists())
			{
				List<String> lines = Files.readAllLines(numberFile.toPath());
				if (!lines.isEmpty() && !lines.get(0).isBlank())
				{
					return lines.get(0).trim();
				}
			}
			if (!xvfb.isAlive())
			{
				throw new IllegalStateException("the test's own Xvfb did not start");
			}
			Thread.sleep(100);
		}
		throw new IllegalStateException("the test's own Xvfb reported no display number in 10s");
	}

	private record Run(int exit, String displaySeen, String optInSeen, String output) {
	}
}
