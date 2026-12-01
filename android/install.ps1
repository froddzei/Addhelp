# Installerar Hemmet på telefonen via adb (Windows/PowerShell) och slår på allt Chefen kan läsa.
# Kör i mappen där hemmet.apk ligger:   .\install.ps1 192.168.1.163:38449
# Lägg till -Assistent för att också göra Hemmet till telefonens digitala assistent (håll in sidoknappen).
param([string]$Phone = "", [string]$Apk = "hemmet.apk", [switch]$Assistent)
$ErrorActionPreference = "Continue"
$pkg = "se.hemmet.app"
if (-not (Test-Path $Apk)) { $Apk = Join-Path $PSScriptRoot "dist\hemmet.apk" }
if ($Phone) { adb connect $Phone }
adb wait-for-device
adb install -r $Apk
foreach ($p in "READ_SMS","READ_CALL_LOG","READ_CONTACTS","READ_CALENDAR","RECORD_AUDIO","READ_MEDIA_AUDIO","POST_NOTIFICATIONS") {
  adb shell pm grant $pkg "android.permission.$p"
}
adb shell cmd notification allow_listener "$pkg/$pkg.NotifListener"
# Får köras i bakgrunden, annars stänger Samsung av Hemmet och notiserna uteblir
adb shell dumpsys deviceidle whitelist "+$pkg" | Out-Null
adb shell cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow
if ($Assistent) { adb shell cmd role add-role-holder android.app.role.ASSISTANT $pkg }
adb shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 | Out-Null
Write-Host "Klart: Hemmet är installerat och har tillgång till sms, samtal, kalender, inspelningar och notiser."
