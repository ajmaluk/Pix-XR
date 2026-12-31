# ChatGPT + Claude review gate — d2k accepted 31 Dec 2026
Verdict: CHANGE order, keep direction. Both reviewed feature list only, not source. Wave A verified by d2k (build/tests/APK/branch), device proof pending.

ACCEPTED (add to plan):
- Wave A+ before/with B: device validation, camera cutout, per-eye lens calibration grid, gyro head rotation every frame + late pose/reprojection, frame pacing, tracking recovery (freeze+label, no jump/click), emergency exit volume-down hold, performance profiles Eco/Balanced/Performance/Cinema/Connect (thermal ladder overrides), benchmarks/log targets.
- Window engine: slots main/left/right, display size/dpi rules (960x600 main start), focus-only keys, resize stretch then change on release, duplicate-app handling, hidden window surface detach, audio focus, layout restore honest.
- Gestures: pinch tuning hysteresis, cursor freeze on close, One Euro ray smoothing, scroll/fling, double pinch, long press, resting hand zone, palm home/control center, flip status.
- Control Center, Home Space/dock, immersion slider, media 180/360/SBS, spatial audio Pix-player only, notifications DND, workspace presets.
- Keyboard: own panel, EN key events, Malayalam clipboard paste restore, one focus.
- Camera: MediaPipe from ARCore CPU image, no second session; hand rate adaptive; hidden work stopped; single resample window texture in distortion shader.
- GPL applies when APK given to any tester: source offer from first tester build. Android developer registration early.
- Corrections: eye tracking needs inward camera (IR preferred not mandatory); DRM varies; stereo virtual yes, natural passthrough no; temp source matters; embedded Shizuku still needs privilege mechanism; anchors can fail; guardian not safety; Connect needs host software; voice STT/translate/TTS separate.
REJECT/NUANCE:
- Auto-recenter off/ask first. Scroll/bar improve upstream not rebuild. Image links decoration. Numbers are start values tune on A54. No eye-driven control.
ORDER: A+ device/smoothness -> B1 hands -> B2 windows/keyboard/dock -> C1 immersion/media -> C2 anchors/widgets -> D1 Connect -> D2 voice/AI -> E release -> F hardware.
Wave B agent: incorporate A+ items that are code-only now (gyro/late pose if not present, tracking recovery, emergency exit, profiles, calibration grid, window slots/focus) without breaking Wave A; report what exists first per slice.
