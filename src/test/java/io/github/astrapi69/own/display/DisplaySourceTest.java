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
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Where a test task that is not headless gets its display, by the operating system the build runs
 * on and the variable {@code OWN_DISPLAY_USE_THE_RUNNERS_DISPLAY}.
 * <p>
 * The harness needs Linux: it starts an Xvfb and measures it through ss and /proc. On Windows and
 * macOS a test task can take the display of the machine, but only on request: on a person's
 * computer that display is the person's screen (mystic-crypt-ui#504), so the request is a variable
 * a CI workflow sets for a runner of its own (mystic-crypt-ui#1111). The {@code os.name} values are
 * the ones the runners report: {@code Windows Server 2025} and {@code Mac OS X}, measured in
 * mystic-crypt-ui's run 48749739203.
 */
class DisplaySourceTest
{

	@ParameterizedTest(name = "{0}, variable [{1}]: {2}")
	@CsvSource(delimiter = '|', nullValues = "null", value = { "Linux|null|OWN_XVFB",
			"Linux|1|OWN_XVFB", "FreeBSD|1|OWN_XVFB", "Windows Server 2025|1|RUNNERS_DISPLAY",
			"Windows 11|1|RUNNERS_DISPLAY", "Mac OS X|1|RUNNERS_DISPLAY",
			"Windows Server 2025|null|REFUSED", "Mac OS X|null|REFUSED", "Mac OS X|''|REFUSED",
			"Windows 11|true|REFUSED", "Windows 11|0|REFUSED" })
	@DisplayName("the source follows the system, and only the variable set to 1 takes the runner's display on Windows and macOS")
	void of_followsTheSystemAndTheVariable(final String osName, final String variable,
		final DisplaySource expected)
	{
		assertEquals(expected, DisplaySource.of(osName, variable));
	}

	@Test
	@DisplayName("a refused task says why, and names both ways out: headless, or the variable on a runner of its own")
	void refusal_namesTheSystemAndBothWaysOut()
	{
		String refusal = DisplaySource.refusal("e2eTest", "Mac OS X");

		assertTrue(refusal.contains("e2eTest"), refusal);
		assertTrue(refusal.contains("Mac OS X"), refusal);
		assertTrue(refusal.contains("Xvfb"), refusal);
		assertTrue(refusal.contains("java.awt.headless"), refusal);
		assertTrue(refusal.contains("OWN_DISPLAY_USE_THE_RUNNERS_DISPLAY=1"), refusal);
	}
}
