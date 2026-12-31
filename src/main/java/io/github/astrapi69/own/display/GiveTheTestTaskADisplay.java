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

import java.util.HashMap;
import java.util.Map;

import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Task;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.testing.Test;

/**
 * The first action of every test task: it gives the task's JVM the build's own display, or no
 * display at all when the task runs headless. On Windows and macOS, where the harness cannot run,
 * it leaves the task the machine's display where the build names the machine a CI runner of its
 * own, and refuses the task otherwise ({@link DisplaySource}).
 * <p>
 * A class rather than a lambda, so that the configuration cache can store it.
 */
final class GiveTheTestTaskADisplay implements Action<Task>
{

	private final Provider<OwnDisplay> ownDisplay;

	GiveTheTestTaskADisplay(Provider<OwnDisplay> ownDisplay)
	{
		this.ownDisplay = ownDisplay;
	}

	@Override
	public void execute(Task task)
	{
		Test test = (Test)task;
		keepAwayFromTheAccessibilityBus(test);
		if (runsHeadless(test))
		{
			withoutDisplay(test);
			test.getLogger().lifecycle("{}: tests run headless, on no display", test.getName());
			return;
		}
		String osName = System.getProperty("os.name");
		switch (DisplaySource.of(osName, System.getenv(DisplaySource.VARIABLE)))
		{
			case RUNNERS_DISPLAY -> test.getLogger().lifecycle(
				"{}: tests run on the display of this machine, {}, since {}=1 names it a CI runner of its own",
				test.getName(), osName, DisplaySource.VARIABLE);
			case REFUSED -> throw new GradleException(
				DisplaySource.refusal(test.getName(), osName));
			case OWN_XVFB -> onTheOwnDisplay(test);
		}
	}

	/**
	 * A desktop session sets {@code GTK_MODULES=gail:atk-bridge}, so every test JVM that loads GTK
	 * connects to the accessibility bus and, where that bus is not there, prints an AT-SPI
	 * dbind-WARNING on its native stderr, past the test results. The tests drive the UI through the
	 * AWT robot, not through that bus (#9, astrapi69/mystic-crypt-ui#695).
	 * <p>
	 * Set here and not while the build is configured: a variable set there makes the task take the
	 * whole environment of that moment, and the configuration cache hands it to every later build
	 */
	private static void keepAwayFromTheAccessibilityBus(Test test)
	{
		if (!test.getEnvironment().containsKey("NO_AT_BRIDGE"))
		{
			test.environment("NO_AT_BRIDGE", "1");
		}
	}

	/** The harness's Xvfb, started by the first test task that asks for it */
	private void onTheOwnDisplay(Test test)
	{
		String display = ownDisplay.get().display();
		test.environment("DISPLAY", display);
		test.environment("E2E_HARNESS_DISPLAY", display);
		test.getLogger().lifecycle(
			"{}: tests run on display {}, from the own-display plugin (its output: {})",
			test.getName(), display, ownDisplay.get().log());
	}

	/** A headless JVM cannot open a window, so it needs no display and no Xvfb */
	private static boolean runsHeadless(Test test)
	{
		return "true".equals(String.valueOf(test.getSystemProperties().get("java.awt.headless")));
	}

	/** No DISPLAY either, so that nothing in the JVM reaches the screen the build was started on */
	private static void withoutDisplay(Test test)
	{
		Map<String, Object> environment = new HashMap<>(test.getEnvironment());
		environment.remove("DISPLAY");
		test.setEnvironment(environment);
	}
}
