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

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * The input focus of the display a test program runs on, moved with the server's own time, as
 * fluxbox moves it when its last window closes. The window manager hears of no time in that, so the
 * time it knows is the older one afterwards (mystic-crypt-ui#962).
 */
final class InputFocus
{

	private static final int REVERT_TO_POINTER_ROOT = 1;

	private static final long CURRENT_TIME = 0;

	private InputFocus()
	{
	}

	/** Moves the focus to the desktop, so that no window has it */
	static void moveToTheDesktop() throws Throwable
	{
		move((x11,
			display) -> (long)Linker.nativeLinker()
				.downcallHandle(x11.findOrThrow("XDefaultRootWindow"),
					FunctionDescriptor.of(JAVA_LONG, ADDRESS))
				.invokeExact(display));
	}

	/**
	 * Moves the focus to a window
	 *
	 * @param window
	 *            the id of its X window
	 */
	static void moveTo(long window) throws Throwable
	{
		move((x11, display) -> window);
	}

	/** Which X window gets the focus, on a connection that is open */
	private interface Target
	{
		long window(SymbolLookup x11, MemorySegment display) throws Throwable;
	}

	private static void move(Target target) throws Throwable
	{
		try (Arena arena = Arena.ofConfined())
		{
			Linker linker = Linker.nativeLinker();
			SymbolLookup x11 = SymbolLookup.libraryLookup("libX11.so.6", arena);
			MemorySegment display = (MemorySegment)linker
				.downcallHandle(x11.findOrThrow("XOpenDisplay"),
					FunctionDescriptor.of(ADDRESS, ADDRESS))
				.invokeExact(MemorySegment.NULL);
			long window = target.window(x11, display);
			int asked = (int)linker
				.downcallHandle(x11.findOrThrow("XSetInputFocus"),
					FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, JAVA_INT, JAVA_LONG))
				.invokeExact(display, window, REVERT_TO_POINTER_ROOT, CURRENT_TIME);
			int closed = (int)linker.downcallHandle(x11.findOrThrow("XCloseDisplay"),
				FunctionDescriptor.of(JAVA_INT, ADDRESS)).invokeExact(display);
			if (asked != 1 || closed != 0)
			{
				throw new IllegalStateException(
					"the X library refused: XSetInputFocus " + asked + ", XCloseDisplay " + closed);
			}
		}
	}

	/** Whether the state comes about within the given time */
	static boolean within(long seconds, BooleanSupplier state) throws InterruptedException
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
}
