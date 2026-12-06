MOTO CAM - Personal camera app (CameraX), v3.6 (tuned for Moto G86 Power)

PHONE HARDWARE THIS IS TUNED FOR (from GSMArena)
- Main 50MP f/1.9 with OIS; ultrawide 8MP f/2.2 (118 degrees); no depth sensor
- Video: rear 4K 30/60, 1080p 60/120; gyro-EIS
- Chipset Dimensity 7300/7400

DESIGN
- Apple-style home screen: full-screen preview, icon toggles at the top (yellow when on),
  zoom circle above a mode scroller (VIDEO / PHOTO) and a large white shutter. Gallery button
  shows your latest photo; flip is an icon. Gear icon opens Settings (FAST/PRO, 4K 30).
- Focus: tap the preview for a yellow focus box; drag the sun beside it to change exposure.
- Zoom: long-press the zoom circle for a row of presets.
- SELFIE (front camera): SKIN smooths skin-tone areas gently while keeping eyes and hair sharp
  (on by default; tap to turn off). FLASH lights the face with a white screen for 0.3 s before
  the shot (shows only on the front camera). Both use the same processing as LOOK.
- STYLE (gear panel): photographic styles applied to every photo: SOFT SKIN (gentle skin
  smoothing, up to 12MP), GLOW (soft halation around bright areas), FILM (lifted blacks, warm
  highlights, fine grain).
- PRO mode also has WB (AUTO, SUN, CLOUD, BULB, FLUO, SHADE) and a live brightness histogram
  above the controls. WB presets follow what the phone supports.
- VIDEO mode: the shutter is a red dot; press to start, press again (red square) to stop.
- TIMER (in the gear panel): off, 3s or 10s countdown before the shot, with big numbers.
- BURST: hold the shutter for half a second to take photos about every 0.35 s until you let go.
  Plain photo mode only (not with SCENE, PORT, LOOK or LIVE).
- PRO mode (mode scroller: VIDEO / PHOTO / PRO): ISO, SHUTTER and FOCUS buttons cycle through
  presets; AUTO leaves that setting to the camera. Values are clamped to the sensor's range.
  If only one of ISO or SHUTTER is manual, the other uses a default (ISO 400, 1/60).

WHAT WORKS
- Live preview (back camera; Flip for front)
- Zoom: pinch, or the zoom button cycling 0.5x / 1x / 2x / 4x / 8x / 16x / 20x.
  Presets above the phone's maximum zoom are skipped.
  If the ultrawide lens will not open, the app uses the main camera and hides 0.5x.
  0.5x switches to the phone's separate ultrawide lens (118 degrees), like the iPhone, when
  CameraX lists one on this phone. If it does not, the 0.5x preset is hidden.
  0.5x uses the ultrawide (only if the phone exposes it). 2x uses the 50MP sensor
  cropped, which stays sharp. 4x and up are digital crops, so detail drops a lot;
  16x and 20x will look very soft. The phone has no telephoto lens.
- Tap the preview to set focus and exposure
- TRACKING: double-tap a subject to keep focus and exposure on that spot. It re-applies every
  half second until you tap elsewhere. It does not follow a moving subject like Apple's
  subject tracking, which uses a dedicated model this app does not have.
- Rule-of-thirds grid and a level line (yellow when level)
- FAST: ~12MP photos, minimal shutter latency (kids, pets). Tap the gear icon to switch.
- PRO (default): full-resolution photos from the 50MP sensor, maximum quality
- SCENE cycles through:
    OFF    normal photo and video
    HDR    the phone's own HDR (CameraX extension, only if the phone offers it; photo only)
    NIGHT  the phone's own Night mode (CameraX extension, only if offered; photo only)
    STACK  this app's own burst: 6 frames aligned and averaged, with shadows lifted.
           Reduces noise in low light. Works with video on. Hold the phone still.
- LOOK ON/OFF: our own photo processing (ImageLook.kt): gray-world white balance, local tone
  mapping (lifts shadows, keeps detail and highlights), and vibrance. Runs on the phone's CPU.
  It does not reduce noise; use STACK for dark scenes. Full-resolution PRO is off while LOOK is on.
- FUSE: two exposures (normal + about -2 EV) merged so clipped highlights come back.
  Output is half resolution, like STACK.
- LOOK at full 50MP resolution on phones that allow a large heap (largeHeap is set in the
  manifest). Falls back to 12MP if memory runs out. Processing is spread across CPU cores.
  LOOK now also reduces noise: coring removes tiny detail wiggles, and colour is smoothed.
  LOOK (v3.1) also: sharpens fine detail (coring keeps noise out), reduces noise more in
  shadows, eases vibrance on skin tones, and rolls off highlights softly.
- GALLERY: built-in viewer for everything the app saved (Pictures/MotoCam and Movies/MotoCam).
  Thumbnails in a grid, newest first. Tap an item to view it full screen (photos pinch-free,
  video with playback controls). Share or delete from the viewer.
- LIVE ON/OFF: Live photos. Each shot saves a still (LIVE_<time>.jpg) and a clip of about 3 seconds
  starting at the press (LIVE_<time>.mp4). In the gallery they show a LIVE badge; press and hold
  the photo to play the clip. Clips include audio.
  The clip includes about 1.5 s before the press (a rolling one-second-segment buffer runs while LIVE
  is on) and 1.5 s after. The still becomes the sharpest frame of the clip.
  Playback in the viewer: PLAY ONCE / LOOP / BOUNCE (Bounce is approximate: it steps backward with seeks).
  Limits: a short gap can appear at segment joins, LIVE uses battery while on, and manual video
  recording is disabled while LIVE is on. Not identical to Apple's Live Photos.
- Everything combines from the Photo button: PORT / POP and LOOK apply to plain photos,
  STACK, FUSE, and LIVE stills. LIVE can run with PORT, POP, and LOOK.
  LIVE can't be combined with SCENE (STACK, FUSE, HDR, NIGHT); turn one off before the other.
  Limit: the LIVE clip itself is not colour-popped, blurred, or looked; only the still is.
- PORT button cycles OFF / PORT BLUR / POP.
  POP (colour pop): the person stays in colour, and the background goes black and white.
  Uses the same person mask and edge refinement as portrait mode.
  Limit: it detects people only, not other objects, so a product or an animal stays grey
  in the background. Object selection would need a different model.
- PORT BLUR: software portrait mode. ML Kit finds the person, a guided filter snaps the
  edge to the photo's real edges, then the background is blurred. No depth sensor, so
  it is weaker than a depth-based blur.
- Video: 4K 30, 4K 60, 1080p 60, 720p 30. Only options this camera reports as supported are shown.
  Saves MP4 with audio to Movies/MotoCam.
- Photos save to Pictures/MotoCam
- Camera and microphone permissions requested at runtime

NOT INCLUDED
- Apple's processing (Smart HDR, Deep Fusion, photographic styles)
- Motion-compensated stacking (moving subjects will ghost in STACK)
- Pano, Cinematic video, ProRAW
- 1080p 120 slow motion (needs a high-speed camera session)
- Depth-based portrait blur, Best Take, Magic Eraser, Smart Gallery

BUILD
Option 1 - Android Studio: open this folder, let it sync, Run or Build > Build APK.
Option 2 - GitHub: push this folder to a repo, then Actions > "Build Free APK" > download the APK artifact.
  The workflow installs Gradle 8.2 itself, so no gradlew wrapper is needed.

NOTES
- Not compiled or tested on a Moto G86 Power yet.
- STACK merges at half of the capture resolution to keep memory manageable.
- If PRO photos fail to bind with video, the app retries at default resolution.
- The ML Kit model is bundled in the APK; portrait mode needs no internet.
