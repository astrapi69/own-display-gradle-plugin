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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/**
 * Opens dialogs over a window that is active, one after the other, and writes down how many got the
 * keyboard.
 * <p>
 * Before each dialog the window gets the focus with the server's own time, so the time fluxbox
 * knows is the older one, and it asks the dialog to take the focus with that. The X server ignores
 * the request, the dialog stands there, and the keyboard stays with the window. A window is active
 * all the time, so nothing that looks for a display without an active window sees it
 * (mystic-crypt-ui#962).
 */
final class DialogsOverAnActiveWindow
{

	private static final int DIALOGS = 12;

	/** How long a window may take to become active */
	private static final long WATCH_SECONDS = 2;

	/** What a test does between two windows takes longer than this */
	private static final long MILLIS_BEFORE_A_DIALOG = 500;

	private static final Pattern WINDOW_ID = Pattern.compile("window id # (0x[0-9a-f]+)");

	private DialogsOverAnActiveWindow()
	{
	}

	/**
	 * @param arguments
	 *            the file the line is written to
	 */
	public static void main(String[] arguments) throws Throwable
	{
		JFrame window = new JFrame("window");
		SwingUtilities.invokeAndWait(() -> {
			window.add(new JTextField("a field of the window", 30));
			window.pack();
			window.setVisible(true);
		});
		int active = 0;
		for (int i = 0; i < DIALOGS; i++)
		{
			if (!InputFocus.within(WATCH_SECONDS, window::isActive))
			{
				throw new IllegalStateException("the window is not active before dialog " + i);
			}
			InputFocus.moveTo(activeWindow());
			Thread.sleep(MILLIS_BEFORE_A_DIALOG);
			JDialog dialog = new JDialog(window, "dialog " + i, false);
			SwingUtilities.invokeAndWait(() -> {
				dialog.add(new JTextField("a field that takes the focus", 30));
				dialog.pack();
				dialog.setVisible(true);
			});
			active += InputFocus.within(WATCH_SECONDS, dialog::isActive) ? 1 : 0;
			SwingUtilities.invokeAndWait(dialog::dispose);
		}
		Files.write(Path.of(arguments[0]), List.of("active: " + active + " of " + DIALOGS));
		SwingUtilities.invokeAndWait(window::dispose);
	}

	/** The window the window manager calls the active one */
	private static long activeWindow() throws Exception
	{
		Process xprop = new ProcessBuilder("xprop", "-root", "_NET_ACTIVE_WINDOW")
			.redirectErrorStream(true).start();
		String answer = new String(xprop.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		Matcher id = WINDOW_ID.matcher(answer);
		if (xprop.waitFor() != 0 || !id.find())
		{
			throw new IllegalStateException("no active window: " + answer);
		}
		return Long.decode(id.group(1));
	}
}
