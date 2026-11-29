# DriveDeck: a free car launcher that learns your roads

An Android 10+ tablet home screen for use next to the car's own infotainment screen. It has no ads, no accounts, and no tracking; everything stays on the tablet.

## What it does

* **Road alerts:** it warns you before speed breakers, potholes and bad patches. Alerts are spoken ("Speed breaker in 80 metres"), beep, and show a big banner, even while Maps is open, via an overlay and a Quick-tag bubble.
* **Auto-detection:** the accelerometer and gyroscope (100 readings/s), rotated into the car's frame after a one-time mount calibration, detect jerks. Each jerk is labelled *speed breaker / pothole / bad patch* by its signal shape, with a confidence %.
* **Clustering:** repeated jerks at the same spot (default within 15 m) merge into one hazard. Each hit refines the position and raises confidence. Driving over it with nothing felt counts as a miss. Five misses in a row make it fade (probably fixed).
* **Learning:** reviewing detections (✓ / Edit / ✗) re-weights future guesses and auto-tunes the detection threshold for your car and mount.
* **Quick tag:** one tap on TAG ROAD, the bubble, the notification or by voice tags "the jerk I just felt", "right here" or "ahead".
* **Everything is stored:** raw sensor and GPS recordings per drive (kept 90 days by default), every event's ±3 s sensor window, all passes, and drive routes. Drive history replays any drive with its jerk timeline. Data exports as CSV or GeoJSON, plus a full backup and restore.
* **Map:** free OpenStreetMap, cached for offline use. Roads are coloured by how rough they were.
* **Home widgets:** move, resize, set up or remove any of them: Next hazard, Road ahead, Road map, Engine panel (OBD-II), Single gauge, Today, Road score, Tag button, Speedometer, Clock, Now playing, App shortcuts.
* **OBD-II:** a Bluetooth ELM327 adapter gives RPM, coolant, battery, load, intake, throttle, fuel and speed, with alert limits and check-engine codes.
* **Night mode:** switches automatically at sunset, with dim amber colours and lower brightness.

## Get the APK

The **Actions** tab builds it on every push (about 5 minutes). Download `DriveDeck.apk` from **Releases**. Each new build installs over the old one and keeps your data.

## First run on the tablet

1. Install the APK and open DriveDeck. The setup screen lists 8 switches; tap each one.
   *Step 6 (battery optimisation off, plus your tablet maker's "auto-start" switch) matters most. Without it the tablet may stop recording mid-drive.*
2. Press Home, choose **DriveDeck**, then **Always**.
3. Mount the tablet firmly. Then open **Settings → Road sensing → Mount calibrated → Start**, park for a few seconds, then drive and brake gently a few times.
4. Just drive. Recording starts above 10 km/h and stops after 5 min parked or when the charger is unplugged.
5. When parked, open **Review** and confirm or correct detections. The app gets better with each answer.

## Notes

* Tile usage follows the OpenStreetMap policy (personal use, cached). Maps © OpenStreetMap contributors.
* The signing key `app/drivedeck.keystore` (password `drivedeck`) is only for your own tablet.
