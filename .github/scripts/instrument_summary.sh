#!/bin/bash
# One line per test from "am instrument -r" output: PASS, FAIL (with the first
# line of the error) or SKIP (the test could not run on this device; the reason
# is the JUnit assumption message).
awk '
  /^INSTRUMENTATION_STATUS: class=/ { cls = substr($0, index($0, "=") + 1); sub(/.*\./, "", cls) }
  /^INSTRUMENTATION_STATUS: test=/ { name = substr($0, index($0, "=") + 1) }
  /^INSTRUMENTATION_STATUS: stack=/ { why = substr($0, index($0, "=") + 1) }
  /^INSTRUMENTATION_STATUS_CODE: / {
    if ($2 == 0) print "PASS  " cls "#" name
    else if ($2 == -4) print "SKIP  " cls "#" name "  (" why ")"
    else if ($2 != 1) print "FAIL  " cls "#" name "  (" why ")"
    why = ""
  }' "${1:-/dev/stdin}" | tr -d '\r'
