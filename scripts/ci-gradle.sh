#!/usr/bin/env bash
# Gradle op GitHub Actions. Lukt het ophalen van bouwonderdelen even niet (te druk, storing), dan probeert hij het later opnieuw.
# Een fout in de code of een mislukte test stopt meteen: die wordt nooit opnieuw geprobeerd.
log=$(mktemp); trap 'rm -f "$log"' EXIT
for wacht in ${CI_GRADLE_WAIT:-30 90 180} 0; do
  ./gradlew "$@" 2>&1 | tee "$log"; rc=${PIPESTATUS[0]}
  [ "$rc" != 0 ] && [ "$wacht" != 0 ] && grep -qE "Could not (GET|HEAD) .*(status code (429|5[0-9][0-9])|timed out|reset)" "$log" || exit "$rc"
  echo "Bouwonderdelen ophalen lukte niet; opnieuw over $wacht seconden."; sleep "$wacht"
done
