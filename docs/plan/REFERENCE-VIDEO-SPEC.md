# Reference video spec — Ajmal 31 Dec 2026
Source: youtube.com/shorts/Sair-8qzfeY (55s, watched frame-by-frame). Quest-style passthrough: floating app/browser screens in kitchen, hand outline + ray line from hand, virtual keyboard typed with both hands, window dragged/resized, screens stay fixed in room while user walks to living room/bedroom, giant TV screen.

Ajmal asks — all added to Pix plan, Wave B/C:
1. Hand gestures: pinch, direct tap, grab, two-hand resize. Ray line from hand (Quest style) + pinch (Vision Pro style), both.
2. Screen position any axis, perfect in that axis: world-locked 6DoF pose (x/y/z + yaw/pitch/roll), axis-lock modes (move only horizontal / only vertical / only depth), snap to vertical, snap angles 15/45/90, tilt lock, stay fixed in place while head/user moves (ARCore anchor).
3. Multiple windows: up to 3 app windows thermal-adaptive, each own pose/size/state.
4. Small map of each window: window-map/minimap overview showing all windows positions around user, tap to focus/summon. (New feature, Wave B.)
5. Summon window to current position anytime: wrist menu / gesture / minimap tap brings window in front of current head pose.
6. Tap screen directly + virtual keyboard typing (two-hand, ray or direct finger tap), EN + Indian languages.
7. Exact Vision Pro/Quest feel target: grab pill under window, ray+pinch, world-locked windows, passthrough.

Honest limits (unchanged): one phone camera = offset passthrough, not natural binocular; hand tracking loses outside camera FOV; walking room-to-room tracking depends ARCore relocalisation, may drift — anchors + summon fix it; heat limits session; text sharpness limited by A54 pixels split per eye. Software can match interaction model; hardware quality gap remains.
Acceptance: device video per feature on A54+Irusu + thermal log; axis-lock unit tests; window pose persists head-turn test; summon <1s; minimap focus test.
