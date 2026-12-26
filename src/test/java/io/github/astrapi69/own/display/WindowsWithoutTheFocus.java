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

import java.awt.Frame;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.swing.JFrame;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/**
 * Opens windows on the display it is started on, one after the other, each in the moment in which
 * it may not get the focus, and writes down how many got it. Then it minimises the last one and
 * writes down whether it stays minimised.
 * <p>
 * The moment is made on purpose. When its last window closes, fluxbox moves the focus to the
 * desktop with the server's own time, and it asks the next window to take the focus with the time
 * of the last event that carried one. Here the focus moves to the desktop right before each window
 * opens, with the same call of the X library, so the time fluxbox names is mostly the older one,
 * and then the X server ignores the request (mystic-crypt-ui#962). Until a window was active for
 * the first time, a fresh display has no {@code _NET_ACTIVE_WINDOW} at all, which is why the first
 * windows count here too.
 */
final class WindowsWithoutTheFocus
{

	/** So many that at least one of them comes up without the focus */
	private static final int WINDOWS = 12;

	/** How long a window may take to become active, and how long the minimised one is watched */
	private static final long WATCH_SECONDS = 2;

	private WindowsWithoutTheFocus()
	{
	}

	/**
	 * @param arguments
	 *            the file the lines are written to
	 */
	public static void main(String[] arguments) throws Throwable
	{
		int active = 0;
		JFrame window = null;
		for (int i = 0; i < WINDOWS; i++)
		{
			if (window != null)
			{
				SwingUtilities.invokeAndWait(window::dispose);
			}
			window = new JFrame("window " + i);
			InputFocus.moveToTheDesktop();
			show(window);
			active += InputFocus.within(WATCH_SECONDS, window::isActive) ? 1 : 0;
		}

		JFrame last = window;
		SwingUtilities.invokeAndWait(() -> last.setExtendedState(Frame.ICONIFIED));
		boolean cameBack = InputFocus.within(WATCH_SECONDS,
			() -> last.getExtendedState() != Frame.ICONIFIED);

		Files.write(Path.of(arguments[0]),
			List.of("active: " + active + " of " + WINDOWS, "came back: " + cameBack));
		SwingUtilities.invokeAndWait(last::dispose);
	}

	private static void show(JFrame frame) throws Exception
	{
		SwingUtilities.invokeAndWait(() -> {
			frame.add(new JTextField("a field that takes the focus", 30));
			frame.pack();
			frame.setVisible(true);
		});
	}
}
