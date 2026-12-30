#!/bin/sh
# Read-only health check. Usage: sh scripts/check.sh https://your-project.vercel.app
export MSYS_NO_PATHCONV=1
S="${1:?Give the address of your service}"
echo "== service"
curl -s -o /dev/null -m 15 -w "voice page: %{http_code} (want 200)\n" "$S/voice.html"
curl -s -o /dev/null -m 15 -w "whatsapp reply without password: %{http_code} (want 401)\n" -X POST "$S/api/reply"
curl -s -o /dev/null -m 15 -w "call notes without password: %{http_code} (want 401)\n" "$S/api/call-notes"
echo "== phone"
[ "$(adb get-state 2>/dev/null | tr -d '\r')" = device ] || { echo "not plugged in (or several phones: set ANDROID_SERIAL), phone part skipped"; exit 0; }
adb shell '
yes() { [ -n "$1" ] && echo ok || echo PROBLEM; }
echo "app running: $(yes "$(pidof dev.aicaller.app)")"
echo "notification access: $(yes "$(settings get secure enabled_notification_listeners | grep dev.aicaller.app)")"
echo "call helper: $(yes "$(ps -A -o ARGS | grep "[d]ev.aicaller.bridge.Bridge wait")")"
echo "battery unrestricted: $(yes "$(dumpsys deviceidle whitelist | grep dev.aicaller.app)")"
dumpsys battery | grep "^  level"
echo "last helper events:"; tail -5 /data/local/tmp/ai-calls.log'
