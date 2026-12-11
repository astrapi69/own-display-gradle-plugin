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

/**
 * Where a test task that is not headless gets its display.
 * <p>
 * The harness gives a display by starting an Xvfb and measures it through {@code /proc} and
 * {@code ss}, which Windows and macOS do not offer. The display those machines do have is, on a
 * person's computer, the person's own screen, and a test that drives a window through the AWT robot
 * would click and type on it, as it once did on Linux (astrapi69/mystic-crypt-ui#504). So on
 * Windows and macOS a test task takes the machine's display only when the build is told that it
 * runs on a CI runner of its own, by the environment variable {@value #VARIABLE} set to {@code 1};
 * without it the task is refused. On every other system the variable changes nothing, and the
 * harness gives the display as before.
 */
enum DisplaySource
{

	/** The build's own Xvfb, from the harness: every system but Windows and macOS */
	OWN_XVFB,

	/** The display of the machine the build runs on: Windows or macOS, with the variable set */
	RUNNERS_DISPLAY,

	/** No display: Windows or macOS without the variable */
	REFUSED;

	/** The environment variable a CI workflow sets for a runner of its own */
	static final String VARIABLE = "OWN_DISPLAY_USE_THE_RUNNERS_DISPLAY";

	/**
	 * Where a test task gets its display
	 *
	 * @param osName
	 *            the system the build runs on, as the property {@code os.name} names it
	 * @param variable
	 *            the value of {@value #VARIABLE}, or null where it is not set
	 * @return the display source
	 */
	static DisplaySource of(final String osName, final String variable)
	{
		if (!isWindowsOrMacOs(osName))
		{
			return OWN_XVFB;
		}
		return "1".equals(variable) ? RUNNERS_DISPLAY : REFUSED;
	}

	/**
	 * The message that refuses a test task on Windows or macOS
	 *
	 * @param taskName
	 *            the name of the refused test task
	 * @param osName
	 *            the system the build runs on
	 * @return the message, with both ways out
	 */
	static String refusal(final String taskName, final String osName)
	{
		return "No display for the tests of " + taskName
			+ ": the own display is an Xvfb the harness measures through /proc, which " + osName
			+ " does not offer, and the display this machine has may be a person's screen."
			+ " Run the task headless (the system property java.awt.headless=true), or, on a CI"
			+ " runner of its own, set " + VARIABLE + "=1 to run it on the runner's display.";
	}

	private static boolean isWindowsOrMacOs(final String osName)
	{
		return osName != null && (osName.startsWith("Windows") || osName.startsWith("Mac"));
	}
}
