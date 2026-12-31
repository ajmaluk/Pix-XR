# Pix Feature List — existing vs new to implement (31 Dec 2026)
Status: DONE code+tests / EXISTS upstream / NEW planned wave. Device proof pending A54+Irusu for all.

EXISTING (upstream android-vision)
- ARCore 6DoF room tracking, planes, passthrough camera, room-painted panorama
- Environments lake/moon/dunes blend, cinema giant screen
- Up to 3 Android app windows (Shizuku virtual displays, touch forwarding)
- Hand tracking 1 hand, pinch click/drag, corner resize, bottom bar push/pull distance 0.6-12m
- Launcher app grid, settings IPD/FOV/lens, gaze dwell optional, wrist palm menu
- Stereo lens distortion, 60Hz, volume/headset button, BT controller/mouse basic
- Thermal guard 43C camera pause / 47C exit, demo video record

DONE WAVE A (Pix new)
- Diagnostics overlay + session log CSV export
- Safe-cancel (tracking loss never clicks)
- Thermal adaptive ladder + hysteresis
- DeviceProfile calibration (Poco constants removed)
- Capture-time head pose (stable hand ray)
- InputArbiter exclusive ownership

NEW WAVE B Interaction
- Grab pill bar close/grab/more, states
- Any-axis drag + axis-lock + vertical/angle snap + tilt lock + world anchor
- Hand ray line + direct tap + two-hand resize
- Multi-window focus/hide/summon to current position
- Window minimap overview, tap focus/summon
- Launcher/workspace/layout save-restore
- Virtual keyboard EN + Malayalam, two-hand
- Controller full + accessibility

NEW WAVE C Immersion
- Passthrough confidence states (live vs cached honest), hand overlay articulated
- Cinema/gaming focus mode, anchors, experimental guardian, depth occlusion
- Screenshot/record/capture, notifications/clock/widgets, files/gallery, browser window
- Guided setup + calibration wizard, Shizuku recovery help

NEW WAVE D Connect+AI
- Pix Connect Mac/Windows virtual display 720p60->1080p local WiFi, input forwarding
- Offline voice EN->Malayalam, on-demand AI (not during XR heavy)
- Embedded bridge feasibility (reduce separate Shizuku)

NEW WAVE E Release
- Golden regression, closed testers, GPL/legal, signing, privacy, v1.0
- Hardware HAL: cooling, BLE controllers, stereo cam feasibility, depth, eye tracking

NOT possible software-only: natural binocular passthrough (1 camera), eye tracking without IR, DRM apps black, more pixels than A54 screen, unlimited heat/session.
