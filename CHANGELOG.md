## Change log
----------------------

Version 1.2
-------------

FIXED:
- a window that is left without the focus gets it: when the last window of a display had closed, fluxbox could ask the
  next Java window to take the focus with a time the X server refuses, so no window was active and a test that types or
  clicks waited for a focus that did not come. When no window has been active for three looks in a row, a tenth of a
  second apart, the harness now has the window manager activate the topmost window that is not minimised, and its log
  names each window it did that for. A display that is not the build's own is left alone (#31)
- a dialog that opens over an active window gets the keyboard: for the same reason it could stay with the window behind
  the dialog, and what a test typed went there. The harness now keeps the time fluxbox names current. A dialog that
  opens within about a tenth of a second after the focus moved can still miss it (#32)
- the display is not reset when its last client leaves: until the window manager was up, Xvfb started over each time,
  lost what clients had written to its root window, and for a moment a second process could be listening on the
  display's socket, which the harness refuses. Three refusals in a row left the build without a display (#30)
- a test JVM gets the environment of the build that runs it: with the configuration cache on, it got the environment of
  the build that had stored the cache entry, so setting, changing or removing a variable afterwards had no effect on
  the tests. `NO_AT_BRIDGE` set in the environment of the build is now kept (#34)

CHANGED:
- the harness needs `xprop` as well and refuses to start without it. On Debian and Ubuntu it is in `x11-utils`, the
  package that also brings `xdpyinfo`, which the harness needed before; other distributions may package it separately.
  A headless test task needs none of the tools (#31, #32)
- the javadoc jar carries no web fonts; a browser shows the pages in its own (#33)

Version 1.1
-------------

ADDED:
- a test task that is not headless runs on Windows and macOS when the build sets
  `OWN_DISPLAY_USE_THE_RUNNERS_DISPLAY=1`, which a CI workflow does for a runner of its own: it then takes the
  runner's display, since the harness and its Xvfb need Linux. Without the variable the task is refused before any
  test JVM starts, and the message names both ways out, headless or the variable. On every other system nothing
  changes (#23)

CHANGED:
- the build runs on Gradle 9.9.4, its distribution checked by the wrapper against the published sha256; the
  functional tests run on Gradle 8.14.4 and 9.9.4 and read a configuration cache report in the shape 9.9.4 writes as
  well as in the older one (#27)
- Spotless 8.12.0; it formats no file differently (#26)
- every GitHub Action is pinned to the commit of its release, and gradle/actions is back on v5.0.2, since v6 bundles
  a caching component under separate terms of use (#24)
- the CI build can be started by hand on any branch (`workflow_dispatch`, #22)
- a test of the harness took the display of the harness's first attempt and failed when the harness had started
  again on another display; it takes the display of the last attempt (#25, #17)

Version 1.0
-------------

CHANGED:
- both plugin IDs are compiled for Java 25, class file version 69, so a build that applies one runs Gradle on
  Java 25: Gradle 8.14.4 or a later 8.14 release, or Gradle 9.1.0 or later, measured with the functional tests,
  which run on 8.14.4 and 9.8.2. Gradle 9.0.0 runs on Java 25 but cannot load the plugins (#13)
- the build runs on JDK 25 in every workflow and on Gradle 9.8.2, its wrapper jar checked against the published
  sha256; a `.gitattributes` keeps the line endings of the wrapper scripts (#13)

ADDED:
- a second plugin ID, `io.github.astrapi69.test-results-complete`: after each test task, every concrete compiled
  class that refers to a JUnit Jupiter, JUnit 4 or TestNG test annotation must have left a result in the task's
  JUnit XML, or the task fails and names the classes, so a test that ends the test JVM with `System.exit` can no
  longer end the task green over classes that never ran. The classes are read when the task has run, so a task
  that sets `testClassesDirs` in its own `register` block is checked too; a class pattern of the build narrows the
  expected classes, a run narrowed with `--tests` or to a method is not checked and says so, and a class known to
  leave no result is declared in `ext.testClassesWithoutResult` with its reason. The configuration cache stores
  and reuses the check. Ported from astrapi69/mystic-crypt-ui's `gradle/test-results-complete.gradle` as of
  `3510e99f` (astrapi69/mystic-crypt-ui#699, #11)
- every test JVM gets `NO_AT_BRIDGE=1`, so the GTK modules a desktop session sets (`GTK_MODULES=gail:atk-bridge`)
  do not connect it to the accessibility bus and print AT-SPI warnings past the test results, as in
  astrapi69/mystic-crypt-ui#695 (#9)
- every test task runs on a display of the build's own: an Xvfb on a random free number from 100 to 999 with
  fluxbox answering on it, used only when the kernel names that Xvfb as the listener on the display's socket.
  Every test JVM's `DISPLAY` is read from `/proc` while it runs, and a JVM on another display, or on none without
  being headless, stops the run. A headless test task gets no display at all. The harness and its tests come from
  mystic-crypt-ui as of astrapi69/mystic-crypt-ui#597 (#1)

FIXED:
- each plugin marker's POM carries the display name and the description of its own plugin; both markers had
  carried the artifact's name and the display check's description, the marker of `test-results-complete`
  included. The artifact's description names both plugins (#14)
