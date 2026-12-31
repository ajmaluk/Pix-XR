# URGENT FIX — Ajmal 31 Dec 20:48
Existing Vision app already on A54. Pix APK not opening / conflicts.
1 Rename app label Vision -> Pix (strings app_name, any hard-coded UI title).
2 Change applicationId dev.kurucan.vision -> in.uthakkan.pix so Pix installs beside Vision, no signature conflict. Keep namespace/code package if safer; update Shizuku authority via ${applicationId}, FileProvider, tests, docs. Check ARCore/Shizuku permission flows with new id.
3 Figure not-opening: check launch activity exported, icon, manifest, native libs arm64, minSdk, crash risks Wave A (diagnostics/thermal/profile init). Add safe startup fallback + log.
4 Build assembleDebug + testDebugUnitTest green. Copy APK to ~/Desktop/Pix.apk, report size/sha256, commit+push Pix-XR pix-development and main.
5 Read REVIEW-GATE-31DEC.md + CONNECT-AI-FEASIBILITY.md in Pix-plan. Wave D future only.
Do not claim device pass; Ajmal installs Pix.apk beside Vision and tests phone-near-eye.
