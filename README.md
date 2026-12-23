# Mirror Tracker 1.3.0 (Minecraft 26.4, Fabric, client-side)

Build (JDK 25):  gradlew.bat build  |  ./gradlew build
Jar: build/libs/mirror-tracker-1.3.0.jar (ignore the -sources jar)
Needs Fabric Loader 0.20.1+ and Fabric API 0.169.4+26.4.

TRIGGER
  Reel in (pull back) a fishing rod named "nuke" = aim at the block in your crosshair,
  run the lamp sequence and start the impact timer.

COMMANDS
  /push <blocks> [blocksZ]     blocks the payload moves per batch (default 1 on both axes)
  /flight <blocks> <time>      calibrate the timer: that many blocks takes that long
                               (measure from the moment you pull the rod).
                               Time: 20, 20s, s20, s.20, 2m, m2, 2m30s, 1:30 ...
                               /flight shows the calibration, /flight clear resets it
  /margin <time>               extra time added to every timer (default 20 s)
  /timer stop                  hide the timer
  /fire                        snap to yaw 3.9, pitch 33.9
  /mirror fire                 same as pulling the nuke rod
  /mirror origin X2720 Z192    set the cannon origin (also: /mirror origin 2720 192)
  /mirror landed <x> <z>       after a shot: corrects the origin by how far it missed
  /mirror status               show origin, push and margin
  /mirror 1 3 5 / 2 4          run lamps manually (X lamps / Z lamps)
  /mirror instafire

TIMER
  Shown right above the XP level: "Impact in m:ss". White, yellow under 30 s, red under 10 s,
  then "IMPACT". Time = flight estimate for the distance + margin.
  One calibration point: time grows in proportion to the distance
  (50 blocks = 20 s  ->  200 blocks = 80 s, plus the margin).
  Add more /flight points at other distances for a more accurate estimate.

Settings (origin, push, margin, calibration) are saved in config/mirror_tracker_26_4.properties.
