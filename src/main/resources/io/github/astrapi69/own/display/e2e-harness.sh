#!/usr/bin/env bash
#
# Runs a command on a display of its own, behind a window manager that is verified to be answering,
# and refuses to start when it is not. The own-display plugin runs it for every Gradle build that
# runs tests. It comes from mystic-crypt-ui, whose issue numbers name the history below.
#
# A display of its own (mystic-crypt-ui#504). The harness used to run the suite on whatever DISPLAY
# it inherited. A shell started from a desktop session carries that session's DISPLAY - on a Wayland
# desktop it is XWayland on :0 - and the robot then clicked and typed on the person's real screen. So
# by default the harness starts an Xvfb on a display number of its own, exports it, and stops it
# again on exit. It refuses to go on when DISPLAY is not that number afterwards.
#
# Not the lowest free number (mystic-crypt-ui#528). It used to let Xvfb pick the lowest free one
# (-displayfd), and builds that follow each other then took the number the build before had just
# given up, while that server was still on its way out: fluxbox could not connect to the new one
# ("Couldn't connect to XServer:0"), three times on CI. Now the harness picks a random number from
# 100 to 999 that has neither a lock file nor a socket, accepts the server only when the lock file
# names its own Xvfb, the socket exists and xdpyinfo answers, and starts again on another number when
# the server or the window manager does not come up, three attempts at most. Stopping waits until
# the number's lock file and socket are gone, so the number is free when the harness ends.
#
# The display a caller already has is used only on request: E2E_USE_CURRENT_DISPLAY=1, for a run
# that is meant to be watched.
#
# A window manager that answers (mystic-crypt-ui#322). The line this once replaced was 'fluxbox
# >/dev/null 2>&1 & sleep 2; ./gradlew ...'. Without a window manager the suite does not fail, it
# waits: one run sat in ComponentDriver.focus for 40 minutes with no output. wmctrl answering is the
# evidence: it asks the display for a window manager and fails when none owns the selection, which
# 'pgrep fluxbox' cannot tell apart from a process that started and died.
#
# A window that is left without the focus gets it (mystic-crypt-ui#962). When the last window closes,
# fluxbox moves the focus to the desktop with the server's own time. It asks the next Java window to
# take the focus with the time of the last event that carried one, and when that is the older of the
# two, the X server ignores the request: the window is there and no window is active, until something
# else happens. So on a display of its own the harness looks after it, and lets the window manager
# activate the topmost window when none has been active for three looks in a row.
#
# A dialog that opens over an active window can lose the keyboard the same way, and then a window is
# active all the time: the dialog stands there and what is typed goes to the window behind it. So the
# harness also changes a property of the root window at each look. fluxbox reads the time of that
# event, and its next request is not older than the last change of the focus. A dialog that opens
# within one look, about a tenth of a second, after such a change can still be too early.
#
# The command runs as a child, not through exec, so that the trap below stops what this script
# started even when the command fails; its exit code is passed through unchanged.
#
# Every Gradle build that runs tests comes here (mystic-crypt-ui#505): the plugin runs this script
# with hold-display.sh as the command, takes the display it reports, and gives it to every test task.
#
# A display measured, not assumed (mystic-crypt-ui#597). A display is accepted only when the kernel
# names the Xvfb the harness started as the listener on its socket (ss -xlp): the lock file is a file
# in /tmp that anybody can write, and on a Wayland desktop Xwayland serves :1 as well as :0. A harness
# under another one checks the display it inherits against the pid of that harness's Xvfb, which it
# is handed in E2E_HARNESS_XVFB_PID. While the command runs, the harness watches the test JVMs and
# reads each one's DISPLAY from /proc: a JVM on another display, or on none without being headless,
# is killed and the run is stopped, with exit 96.
#
# Usage: e2e-harness.sh [gradle arguments...]   (default: test)
# Environment:
#   E2E_USE_CURRENT_DISPLAY=1  run on the inherited DISPLAY instead of an own Xvfb. The harness sets
#                              it for the command it runs, whose display is then settled
#   E2E_HARNESS_XVFB_PID       the pid of the Xvfb behind that settled display. The harness sets it
#                              for the command it runs; a harness that inherits it uses the display
#                              only when its socket belongs to that pid (mystic-crypt-ui#597).
#                              Without it, the opt-in is a person's choice of the current display
#   E2E_RUN_COMMAND            the command to run, ./gradlew by default. The plugin runs
#                              hold-display.sh through it, the harness's own test a stub
#   E2E_SCREEN                 the own Xvfb's screen, 1920x1200x24 by default
#   E2E_WM_WAIT_SECONDS        how long to wait for the window manager, 15 by default
#   E2E_DISPLAY_ATTEMPTS       how often an own display is started before giving up, 3 by default
set -euo pipefail

WM_WAIT_SECONDS="${E2E_WM_WAIT_SECONDS:-15}"
XVFB_WAIT_SECONDS="${E2E_XVFB_WAIT_SECONDS:-15}"
DISPLAY_ATTEMPTS="${E2E_DISPLAY_ATTEMPTS:-3}"
SCREEN="${E2E_SCREEN:-1920x1200x24}"
RUN_COMMAND="${E2E_RUN_COMMAND:-./gradlew}"
WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/own-display.XXXXXX")"
WM_LOG="$WORK_DIR/fluxbox.log"
XVFB_LOG="$WORK_DIR/xvfb.log"
STOPPED_FILE="$WORK_DIR/stopped"
FOCUS_LOOK_SECONDS="0.1"
FOCUS_LOOKS=3
TIME_PROPERTY="_OWN_DISPLAY_TIME"
HARNESS_PARENT="$PPID"

xvfb_pid=""
fluxbox_pid=""
focus_keeper_pid=""
display_number=""
reason=""
command_pid=""
watcher_pid=""

say() { printf '==> %s\n' "$*"; }
die() { printf 'e2e-harness: %s\n' "$*" >&2; exit 1; }

lock_pid() { tr -d ' \n' 2>/dev/null <"/tmp/.X$1-lock" || true; }

# stops what this harness started on its display, and waits until the display's lock file and socket
# are gone, so that the number is free again when this returns (mystic-crypt-ui#528)
stop_display() {
  local pid waited=0
  for pid in "$focus_keeper_pid" "$fluxbox_pid" "$xvfb_pid"; do
    [ -n "$pid" ] || continue
    kill "$pid" 2>/dev/null || true
    wait "$pid" 2>/dev/null || true
  done
  if [ -n "$display_number" ] && [ -n "$xvfb_pid" ]; then
    while [ "$waited" -lt 50 ] && { [ "$(lock_pid "$display_number")" = "$xvfb_pid" ] \
      || { [ -e "/tmp/.X11-unix/X$display_number" ] && [ ! -e "/tmp/.X$display_number-lock" ]; }; }; do
      sleep 0.1
      waited=$((waited + 1))
    done
  fi
  focus_keeper_pid=""
  fluxbox_pid=""
  xvfb_pid=""
  display_number=""
}

# a process and everything below it, one pid per line
descendants() {
  local queue="$1" next pid
  while [ -n "$queue" ]; do
    next=""
    for pid in $queue; do
      printf '%s\n' "$pid"
      next="$next $(ps -o pid= --ppid "$pid" 2>/dev/null | tr '\n' ' ' || true)"
    done
    queue="$(echo $next)"
  done
}

# signals a process and everything below it, TERM unless another signal is given
stop_tree() {
  local pids
  pids="$(descendants "$1" | tr '\n' ' ')"
  # shellcheck disable=SC2086
  kill -"${2:-TERM}" $pids 2>/dev/null || true
}

stop_started() {
  if [ -n "$watcher_pid" ]; then kill "$watcher_pid" 2>/dev/null || true; fi
  if [ -n "$command_pid" ]; then stop_tree "$command_pid"; fi
  stop_display
  rm -rf "$WORK_DIR"
}
trap stop_started EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

require() {
  command -v "$1" >/dev/null 2>&1 || die "$1 is not installed. $2"
}

# a random display number from 100 to 999 without a lock file or a socket: never the lowest free
# number, which is the one a build that has just ended gave up (mystic-crypt-ui#528)
free_display_number() {
  local tries=0 number
  while [ "$tries" -lt 200 ]; do
    number=$((100 + RANDOM % 900))
    if [ ! -e "/tmp/.X$number-lock" ] && [ ! -e "/tmp/.X11-unix/X$number" ]; then
      printf '%s' "$number"
      return 0
    fi
    tries=$((tries + 1))
  done
  return 1
}

# starts an Xvfb on the given number and returns once it is this harness's own server: the lock file
# names its pid, the socket exists, and a client gets through. Fails with the reason otherwise.
# -noreset: without it Xvfb starts over each time its last client leaves, and here every client leaves
# before the window manager comes. Starting over, it runs xkbcomp again, and until that child has
# started it holds the display's socket as well, so the kernel names two listeners; a client that comes
# at that moment may be turned away (#30)
start_xvfb() {
  local number="$1" waited=0
  Xvfb ":$number" -noreset -nolisten tcp -screen 0 "$SCREEN" >"$XVFB_LOG" 2>&1 &
  xvfb_pid=$!
  display_number="$number"
  until [ "$(lock_pid "$number")" = "$xvfb_pid" ] && [ -S "/tmp/.X11-unix/X$number" ] \
    && xdpyinfo -display ":$number" >/dev/null 2>&1; do
    if ! kill -0 "$xvfb_pid" 2>/dev/null; then
      reason="Xvfb exited while starting up on :$number. Its output: $(cat "$XVFB_LOG" 2>/dev/null)"
      return 1
    fi
    if [ "$waited" -ge "$((XVFB_WAIT_SECONDS * 10))" ]; then
      reason="Xvfb on :$number did not come up as this harness's own server within ${XVFB_WAIT_SECONDS}s"
      return 1
    fi
    sleep 0.1
    waited=$((waited + 1))
  done
}

# the pids listening on a display's socket, path and abstract, as the kernel reports them; empty when
# nobody listens there, or only a process this user cannot see
socket_owners() {
  { ss -xlpn 2>/dev/null || true; } | grep -E "[[:space:]]@?/tmp/\.X11-unix/X$1[[:space:]]" \
    | grep -o 'pid=[0-9]*' | cut -d= -f2 | sort -u | tr '\n' ' ' | sed 's/ $//' || true
}

# 'pid 11150 (Xwayland)' for each pid, so that a refusal names what is there
describe_pids() {
  local pid described=""
  for pid in $1; do
    described="$described${described:+, }pid $pid ($(ps -o comm= -p "$pid" 2>/dev/null || echo gone))"
  done
  printf '%s' "${described:-nobody this user can see}"
}

# succeeds when the kernel names the given pid, and no other, as the listener on the display's socket,
# and fails with the reason otherwise (mystic-crypt-ui#597)
socket_belongs_to() {
  local owners
  owners="$(socket_owners "$1")"
  if [ "$owners" != "$2" ]; then
    reason="the socket of :$1 belongs to $(describe_pids "$owners"), not to pid $2 (mystic-crypt-ui#597)"
    return 1
  fi
  say "the socket of :$1 belongs to pid $2"
}

# A harness under another one - the plugin in a build that a harness runs (mystic-crypt-ui#505) - is
# handed that harness's display with E2E_USE_CURRENT_DISPLAY=1, and the pid of its Xvfb. The opt-in
# alone cannot tell that display from the desktop's, so it is used only when its socket belongs to
# that Xvfb (mystic-crypt-ui#597)
inherit_harness_display() {
  [[ "$DISPLAY" =~ ^:([0-9]+)(\.[0-9]+)?$ ]] \
    || die "not using DISPLAY $DISPLAY: it is not a local display, so it is not the Xvfb (pid $E2E_HARNESS_XVFB_PID) of the harness this one runs under (mystic-crypt-ui#597)"
  socket_belongs_to "${BASH_REMATCH[1]}" "$E2E_HARNESS_XVFB_PID" \
    || die "not using $DISPLAY, which is not the Xvfb of the harness this one runs under: $reason"
  say "using $DISPLAY, the Xvfb (pid $E2E_HARNESS_XVFB_PID) of the harness this one runs under"
}

# whether a process is a Gradle test JVM, by the name Gradle gives it on its command line
is_test_jvm() {
  local cmdline
  cmdline="$(tr '\0' ' ' 2>/dev/null <"/proc/$1/cmdline")" || return 1
  [[ "$cmdline" == *"Gradle Test Executor"* ]]
}

# one variable from the environment a process was started with; fails when /proc cannot be read
environment_of() {
  local entry entries=()
  mapfile -d '' -t entries 2>/dev/null <"/proc/$1/environ" || return 1
  for entry in "${entries[@]}"; do
    if [[ "$entry" == "$2="* ]]; then
      printf '%s' "${entry#"$2="}"
      return 0
    fi
  done
}

# headless as the JVM sees it: the last java.awt.headless on its command line, or in _JAVA_OPTIONS,
# which the JVM reads after the command line. The plugin gives a headless test task no DISPLAY, and
# Gradle puts the property on the command line (measured with Gradle 9.7.1, mystic-crypt-ui#597)
is_headless() {
  local value="" word args=() options=()
  mapfile -d '' -t args 2>/dev/null <"/proc/$1/cmdline" || return 1
  read -ra options <<<"$(environment_of "$1" _JAVA_OPTIONS || true)"
  for word in "${args[@]}" "${options[@]}"; do
    case "$word" in -Djava.awt.headless=*) value="${word#-Djava.awt.headless=}" ;; esac
  done
  [ "$value" = "true" ]
}

# Stops the run for the given reason: the command, and the test JVM when one is named. The reason is
# said first, in the harness's output as well as for its exit: a build that sees its test JVM end asks
# for the display again at once, while this harness is still alive taking the display down, and must
# find the reason already there (mystic-crypt-ui#600). Then the command, so that it does not go on for
# the moment between the two, then the JVM
stop_the_run() {
  printf '%s' "$1" >"$STOPPED_FILE"
  printf 'e2e-harness: %s\n' "$1" >&2
  stop_tree "$2"
  if [ -n "${3:-}" ]; then stop_tree "$3" KILL; fi
}

# Watches the test JVMs of this run until the command ends (mystic-crypt-ui#597): each 'Gradle Test
# Executor' among the children of the process that started this harness - the build, when the plugin
# borrows a display for its test tasks - and among the children of the command. Its DISPLAY is read
# from /proc, which is the environment the JVM was started with, not the one the build meant to give
# it. A JVM on another display, or on none without being headless, is killed, and the command with
# it, so that this harness ends and the plugin starts no further test task on its display. A
# JVM whose environment cannot be read counts as one on another display. The watcher looks every 0.2
# seconds, and a Gradle test JVM takes longer than that to start before it can open a window. When
# the watcher itself ends early, the run is stopped as well: nothing would guard it any more
watch_test_jvms() {
  local command_pid="$1" display="$2" parents="$1" seen=" " watched=0 pid jvm_display finished=""
  set +e
  trap '[ -n "$finished" ] || stop_the_run "the watcher of the test JVMs ended early, so nothing guarded the run any more (mystic-crypt-ui#597)" "$command_pid"' EXIT
  [ "$HARNESS_PARENT" -gt 1 ] && parents="$HARNESS_PARENT,$command_pid"
  while kill -0 "$command_pid" 2>/dev/null; do
    for pid in $(ps -o pid= --ppid "$parents" 2>/dev/null); do
      case "$seen" in *" $pid "*) continue ;; esac
      is_test_jvm "$pid" || continue
      jvm_display="$(environment_of "$pid" DISPLAY)" || jvm_display="<unreadable>"
      if [ "$jvm_display" = "$display" ]; then
        say "test JVM pid $pid runs on $display"
      elif [ -z "$jvm_display" ] && is_headless "$pid"; then
        say "test JVM pid $pid runs headless, without DISPLAY"
      elif is_test_jvm "$pid"; then
        stop_the_run "stopped the run: test JVM pid $pid had DISPLAY=${jvm_display:-<none, and it is not headless>}, not $display, the display of this harness (mystic-crypt-ui#597)" \
          "$command_pid" "$pid"
        finished=1
        return 0
      else
        continue
      fi
      seen="$seen$pid "
      watched=$((watched + 1))
    done
    sleep 0.2
  done
  say "watched $watched test JVM(s) among the children of pid ${parents/,/ and pid }"
  finished=1
}

# a window manager that answers on DISPLAY, started when none does (mystic-crypt-ui#322); fails with the reason
start_window_manager() {
  local wm waited=0
  if wm="$(wmctrl -m 2>/dev/null | sed -n 's/^Name: //p')" && [ -n "$wm" ]; then
    say "window manager already running on $DISPLAY: $wm"
    return 0
  fi
  require fluxbox "No window manager answers on $DISPLAY. Install it (sudo apt-get install -y
  fluxbox) or start your own before running this."
  # the log is a file, not /dev/null: when fluxbox refuses to start, its reason is the only thing
  # that explains the abort below
  fluxbox >"$WM_LOG" 2>&1 &
  fluxbox_pid=$!
  say "started fluxbox (pid $fluxbox_pid) on $DISPLAY (log: $WM_LOG)"
  until wm="$(wmctrl -m 2>/dev/null | sed -n 's/^Name: //p')" && [ -n "$wm" ]; do
    if ! kill -0 "$fluxbox_pid" 2>/dev/null; then
      reason="fluxbox exited while starting up. Its output: $(cat "$WM_LOG" 2>/dev/null)"
      return 1
    fi
    if [ "$waited" -ge "$WM_WAIT_SECONDS" ]; then
      reason="fluxbox did not answer wmctrl within ${WM_WAIT_SECONDS}s. Its output is in $WM_LOG.
  Not starting the tests: without a window manager the sign-in dialog never takes focus and the
  suite hangs instead of failing (mystic-crypt-ui#322)."
      return 1
    fi
    sleep 1
    waited=$((waited + 1))
  done
  say "window manager answering after ${waited}s: $wm"
}

# the topmost window the window manager manages that is not minimised; fails when there is none
topmost_window() {
  local windows index
  read -ra windows <<<"$(xprop -root _NET_CLIENT_LIST_STACKING 2>/dev/null | sed -n 's/^.*window id # //p' | tr -d ',')"
  for ((index = ${#windows[@]} - 1; index >= 0; index--)); do
    if [[ "$(xprop -id "${windows[index]}" WM_STATE 2>/dev/null)" == *"window state: Normal"* ]]; then
      printf '%s' "${windows[index]}"
      return 0
    fi
  done
  return 1
}

# the change of a property of the root window is an event with the server's time in it, and the window
# manager reads it
pass_the_time() {
  xprop -root -format "$TIME_PROPERTY" 32c -set "$TIME_PROPERTY" 1 2>/dev/null
}

# keeps the time the window manager knows current, so that a dialog over an active window gets the
# keyboard, and gives the topmost window the focus whenever no window has been active for some looks in a row, until
# it is stopped (mystic-crypt-ui#962). It says so once per window, so that the log tells how often
keep_the_focus() {
  local looks=0 window given=" "
  set +e
  while kill -0 "$xvfb_pid" 2>/dev/null; do
    sleep "$FOCUS_LOOK_SECONDS"
    pass_the_time
    # 0x0 is no window, and until the first window was active there is no such property at all
    if [[ "$(xprop -root _NET_ACTIVE_WINDOW 2>/dev/null)" == *"window id # 0x"[1-9a-f]* ]]; then
      looks=0
      continue
    fi
    looks=$((looks + 1))
    [ "$((looks % FOCUS_LOOKS))" -eq 0 ] || continue
    window="$(topmost_window)" || continue
    wmctrl -i -a "$window" 2>/dev/null
    case "$given" in *" $window "*) continue ;; esac
    given="$given$window "
    say "no window was active, so window $window was given the focus (mystic-crypt-ui#962)"
  done
}

# only on a display this harness started: on a person's display the focus is the person's
start_focus_keeper() {
  keep_the_focus &
  focus_keeper_pid=$!
  say "started the focus keeper (pid $focus_keeper_pid) on $DISPLAY"
}

start_own_display() {
  require Xvfb "Install it (sudo apt-get install -y xvfb), or run on a display you already have
  with E2E_USE_CURRENT_DISPLAY=1."
  local attempt=1 number
  while :; do
    number="$(free_display_number)" || die "no free display number between 100 and 999"
    if start_xvfb "$number"; then
      say "started Xvfb (pid $xvfb_pid) on :$number"
      export DISPLAY=":$number"
      [ "$DISPLAY" = ":$number" ] \
        || die "DISPLAY is '$DISPLAY' after starting Xvfb on :$number - not running on a display that is not this harness's own"
      if socket_belongs_to "$number" "$xvfb_pid" && start_window_manager; then
        start_focus_keeper
        return 0
      fi
    fi
    printf 'e2e-harness: attempt %s of %s on :%s failed: %s\n' "$attempt" "$DISPLAY_ATTEMPTS" \
      "$number" "$reason" >&2
    stop_display
    [ "$attempt" -lt "$DISPLAY_ATTEMPTS" ] \
      || die "no display of its own came up in $DISPLAY_ATTEMPTS attempts; the last reason is above"
    attempt=$((attempt + 1))
  done
}

require wmctrl "Whether a window manager is running cannot be measured without it, and this script
  will not fall back to sleeping and hoping (mystic-crypt-ui#322). Install it: sudo apt-get install -y wmctrl"
require xdpyinfo "Install it: sudo apt-get install -y x11-utils"
require xprop "Install it: sudo apt-get install -y x11-utils"
require ss "Who listens on a display's socket cannot be measured without it, and a lock file in /tmp
  is no evidence (mystic-crypt-ui#597). Install it: sudo apt-get install -y iproute2"

if [ "${E2E_USE_CURRENT_DISPLAY:-}" = "1" ]; then
  [ -n "${DISPLAY:-}" ] || die "E2E_USE_CURRENT_DISPLAY=1, but DISPLAY is not set"
  if [ -n "${E2E_HARNESS_XVFB_PID:-}" ]; then
    inherit_harness_display
  else
    say "using the current display $DISPLAY (E2E_USE_CURRENT_DISPLAY=1)"
  fi
  xdpyinfo -display "$DISPLAY" >/dev/null 2>&1 \
    || die "no X display answers on $DISPLAY - nothing is listening there"
  start_window_manager || die "$reason"
else
  start_own_display
  export E2E_HARNESS_XVFB_PID="$xvfb_pid"
fi

if [ "$#" -eq 0 ]; then set -- test; fi
# The command runs on a display this harness chose and checked - its own, or the one it was told to
# use. It is told so: a Gradle build under the harness asks the harness once more for a display for
# its test tasks (the plugin, mystic-crypt-ui#505), and without this it would start a second Xvfb
# next to this one instead of using it
export E2E_USE_CURRENT_DISPLAY=1
say "running on $DISPLAY: $RUN_COMMAND $*"
# In the background, so that the watcher can stop it, and with this script's input handed on: a
# background command would read /dev/null, and the hold command holds the display until its input ends
"$RUN_COMMAND" "$@" <&0 &
command_pid=$!
watch_test_jvms "$command_pid" "$DISPLAY" &
watcher_pid=$!
set +e
wait "$command_pid"
status=$?
wait "$watcher_pid"
set -e
command_pid=""
watcher_pid=""
# the reason is in the output already, said before anything was stopped (mystic-crypt-ui#600)
if [ -s "$STOPPED_FILE" ]; then
  exit 96
fi
exit "$status"
