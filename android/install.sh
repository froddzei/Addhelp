#!/usr/bin/env bash
# Installs Hemmet on a phone over adb and turns on everything Chefen can read,
# so nothing has to be done by hand on the phone.
#   USB:   plug in the phone (allow USB debugging once), then ./install.sh
#   Wi-Fi: ./install.sh 192.168.1.163:PORT [PAIRPORT PAIRCODE]
set -euo pipefail
cd "$(dirname "$0")"
PKG=se.hemmet.app
if [ $# -ge 3 ]; then adb pair "${1%:*}:$2" "$3"; fi
if [ $# -ge 1 ]; then adb connect "$1"; fi
adb wait-for-device
adb install -r dist/hemmet.apk
for p in READ_SMS READ_CALL_LOG READ_CONTACTS READ_CALENDAR RECORD_AUDIO READ_MEDIA_AUDIO POST_NOTIFICATIONS; do
  adb shell pm grant $PKG android.permission.$p 2>/dev/null || echo "Kunde inte ge $p (äldre Android?)"
done
adb shell cmd notification allow_listener $PKG/$PKG.NotifListener || true
# Får köras i bakgrunden, annars stänger Samsung av Hemmet och notiserna uteblir
adb shell dumpsys deviceidle whitelist +$PKG >/dev/null || true
adb shell cmd appops set $PKG RUN_ANY_IN_BACKGROUND allow || true
adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null
echo "Klart: Hemmet är installerat och har tillgång till sms, samtal, kalender, inspelningar och notiser."
