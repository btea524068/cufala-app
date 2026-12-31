#!/bin/bash
# Installs the APK on the emulator, gives it its permissions, then "drives" toward a real speed camera
# with mock GPS and records screenshots and what the app said.
set -x
mkdir -p shots
P=tw.aliang.kaiche
adb install -r out/kaiche.apk
adb shell pm grant $P android.permission.ACCESS_FINE_LOCATION
adb shell pm grant $P android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
adb shell cmd notification allow_listener $P/$P.MusicListener
adb shell dumpsys deviceidle whitelist +$P
adb shell settings put secure location_mode 3
adb logcat -c
adb shell am start -n $P/.MainActivity
sleep 6
adb exec-out screencap -p > shots/01_main.png
adb shell am start -n $P/.MainActivity -a $P.START
sleep 5
# Camera: 國道一號南向306.1公里 (120.2315, 23.16412), watches southbound. Start 1.6 km north, drive south at ~108 km/h.
python3 - <<'PY' > route.txt
import math
lat0, lon0 = 23.16412, 120.2315
for i in range(0, 62):
    d = 1650 - i * 30   # 30 m per second = 108 km/h
    lat = lat0 + d / 111320.0
    print(f"{lon0:.6f} {lat:.6f}")
PY
n=0
while read lon lat; do
  adb emu geo fix $lon $lat
  n=$((n+1))
  if [ $n -eq 25 ] || [ $n -eq 45 ]; then adb exec-out screencap -p > shots/0${n}_drive_app.png; fi
  sleep 1
done < route.txt
adb shell input keyevent KEYCODE_HOME
sleep 1
# Floating window over the home screen while approaching another camera (國道一號北向309.1公里, watches northbound),
# this time at ~130 km/h so the overspeed alert must fire here (and must NOT fire on the first route at 108).
python3 - <<'PY' > route2.txt
lat0, lon0 = 23.137453, 120.23468
for i in range(0, 34):
    d = 1150 - i * 36
    print(f"{lon0:.6f} {lat0 - d/111320.0:.6f}")
PY
n=0
while read lon lat; do
  adb emu geo fix $lon $lat
  n=$((n+1))
  if [ $n -eq 8 ] || [ $n -eq 30 ]; then adb exec-out screencap -p > shots/1${n}_float.png; fi
  sleep 1
done < route2.txt
adb shell am start -n $P/.SettingsActivity
sleep 3
adb exec-out screencap -p > shots/20_settings.png
adb shell am start -n $P/.MainActivity
sleep 2
adb exec-out screencap -p > shots/21_main_after.png
adb logcat -d -s Kaiche:V AndroidRuntime:E > shots/logcat.txt
adb logcat -d | grep -iE "kaiche|FATAL|AndroidRuntime" | tail -300 > shots/logcat_all.txt
echo "=== spoken ==="; grep "SAY:" shots/logcat.txt
grep -q "FATAL EXCEPTION" shots/logcat_all.txt && echo "CRASH FOUND" > shots/CRASH.txt
true
