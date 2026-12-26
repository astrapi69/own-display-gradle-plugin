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

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.awt.Frame;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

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
			moveTheFocusToTheDesktop();
			show(window);
			active += within(WATCH_SECONDS, window::isActive) ? 1 : 0;
		}

		JFrame last = window;
		SwingUtilities.invokeAndWait(() -> last.setExtendedState(Frame.ICONIFIED));
		boolean cameBack = within(WATCH_SECONDS, () -> last.getExtendedState() != Frame.ICONIFIED);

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

	/** Whether the state comes about within the given time */
	private static boolean within(long seconds, BooleanSupplier state) throws InterruptedException
	{
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
		while (System.nanoTime() < end)
		{
			if (state.getAsBoolean())
			{
				return true;
			}
			Thread.sleep(20);
		}
		return state.getAsBoolean();
	}

	private static void moveTheFocusToTheDesktop() throws Throwable
	{
		int revertToPointerRoot = 1;
		long currentTime = 0;
		try (Arena arena = Arena.ofConfined())
		{
			Linker linker = Linker.nativeLinker();
			SymbolLookup x11 = SymbolLookup.libraryLookup("libX11.so.6", arena);
			MemorySegment display = (MemorySegment)linker
				.downcallHandle(x11.findOrThrow("XOpenDisplay"),
					FunctionDescriptor.of(ADDRESS, ADDRESS))
				.invokeExact(MemorySegment.NULL);
			long desktop = (long)linker.downcallHandle(x11.findOrThrow("XDefaultRootWindow"),
				FunctionDescriptor.of(JAVA_LONG, ADDRESS)).invokeExact(display);
			int asked = (int)linker
				.downcallHandle(x11.findOrThrow("XSetInputFocus"),
					FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, JAVA_INT, JAVA_LONG))
				.invokeExact(display, desktop, revertToPointerRoot, currentTime);
			int closed = (int)linker.downcallHandle(x11.findOrThrow("XCloseDisplay"),
				FunctionDescriptor.of(JAVA_INT, ADDRESS)).invokeExact(display);
			if (asked != 1 || closed != 0)
			{
				throw new IllegalStateException(
					"the X library refused: XSetInputFocus " + asked + ", XCloseDisplay " + closed);
			}
		}
	}
}
