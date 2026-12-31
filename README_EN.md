[简体中文](README.md) | **English**

# AI Photo Coach

An Android camera app that coaches you while you shoot — and turns **photos, motion photos and long videos** into side-by-side (SBS) naked-eye 3D. It checks framing live, matches reference poses, recommends portrait lenses and fill light, picks the best frame from a burst, suggests scene-aware color looks, and can call an optional OpenAI-compatible vision model for shot advice and photo ideas. Built with Kotlin, CameraX 1.6, Camera2 interop and Material 3; UI available in Simplified Chinese and English.

<p align="center">
  <img src="docs/screenshots/hero.jpg" alt="AI Photo Coach overview" width="100%">
</p>

## Highlights

- **A camera that teaches you** — live framing score, subject placement, portrait lens + light-direction advice, fill-light hint, and one-tap switch to the suggested zoom
- **Pose presets for everyone** — **17 built-in portrait / pose presets** with silhouette and target-box matching
- **A complete naked-eye 3D toolkit** — single photos, motion photos and long videos all become SBS 3D
- **Long videos in the background** — import a video, export 3D SBS with an ongoing progress notification and cancel action
- **More than a camera** — burst best-shot scoring, scene detection, 22 color looks and an in-app editor
- **Optional cloud AI** — bring your own API key and get scene critique plus 3 step-by-step photo ideas in Chinese or English

## Screenshots

> These are feature illustrations rendered from the built-in preset assets to showcase the main selling points; the installed APK is the source of truth for the live UI.

<table>
  <tr>
    <td width="33%" align="center"><img src="docs/screenshots/01-ai-coach.jpg" alt="AI composition coach"><br><b>AI composition coach</b><br>Live score, subject placement, light and move guidance</td>
    <td width="33%" align="center"><img src="docs/screenshots/02-lens-coach.jpg" alt="Portrait lens and light coach"><br><b>Portrait lens + light coach</b><br>Full / half / close-up, lens and fill-light advice</td>
    <td width="33%" align="center"><img src="docs/screenshots/03-presets.jpg" alt="17 portrait and pose presets"><br><b>17 portrait / pose presets</b><br>Silhouette and target-box matching</td>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="docs/screenshots/04-stereo-3d.jpg" alt="Naked-eye 3D SBS"><br><b>Naked-eye 3D SBS</b><br>One photo to an adjustable side-by-side pair</td>
    <td width="33%" align="center"><img src="docs/screenshots/05-motion-photo.jpg" alt="Motion photo and 3D motion"><br><b>Motion photo + 3D motion</b><br>1.5 s clip, long-press playback, GPU 3D export</td>
    <td width="33%" align="center"><img src="docs/screenshots/06-cloud-ai.jpg" alt="Cloud AI ideas"><br><b>Cloud AI ideas</b><br>Scene critique and 3 step-by-step shot ideas</td>
  </tr>
  <tr>
    <td colspan="3" align="center"><img src="docs/screenshots/07-video-3d.jpg" alt="Video import and long-video 3D SBS export" width="33%"><br><b>Video import + long-video 3D SBS in the background</b><br>Sequential decode, GPU warp, audio passthrough, notification progress and cancel</td>
  </tr>
</table>

## Features

| Area | What you get |
| --- | --- |
| **Camera** | Photo, Video, Pro (manual ISO / shutter / white balance / focus), QR scan, Night and Portrait where the device supports CameraX Extensions, plus Dual front + back picture-in-picture video. Burst capture, flash / screen flash, HDR / Ultra HDR, 3:4 / 9:16 / 1:1 aspect presets, RAW (DNG), grids, level, histogram, focus peaking, self-timer and volume-key shutter. |
| **AI composition coach** | On-device ML Kit analysis with live framing scores, subject placement, horizon level and move/zoom arrows. |
| **Portrait lens & light coach** | Pick full body / half body / close-up; the app estimates distance, reads the background and light direction, recommends ultra-wide / main / tele, says whether fill light is needed, and can switch to the suggested zoom in one tap. |
| **Continuous zoom wheel** | Horizontal ruler wheel for stepless zoom, while keeping the preset chips and pinch-to-zoom. |
| **Naked-eye 3D SBS** | Turns one photo into a side-by-side pseudo-stereo image with face-anchored foreground parallax, adjustable strength, L/R swap, tap-to-hide controls and SBS saving. |
| **Motion photo & 3D motion** | One shutter press records a 1.5 s clip plus a cover still as a single motion photo; long-press to play in the viewer, then return to the still without size jumps; export a GPU-shader 3D SBS motion photo in one tap. |
| **Video import & long-video 3D** | Import videos from the system picker into DCIM/CustomCamera, then convert any video into a side-by-side 3D SBS MP4. Sequential decode + GPU shader + hardware H.264 encode + original audio passthrough; runs in a foreground service with progress and cancel in the notification, and saves the result back to the gallery. |
| **Reference matching** | Pick a reference photo from the gallery or from **17 built-in portrait/pose presets**; the app overlays a silhouette and target box, scores how closely you match, and guides you into place. |
| **Burst best-shot** | Hold the shutter to capture a burst; the app scores sharpness, open eyes and smiles, then recommends the best frame. |
| **Scene & looks** | On-device scene detection recommends a color look; the editor includes **22 color looks**, strength control, before/after compare and crop/rotate/flip. |
| **Cloud AI (optional)** | Bring your own OpenAI-compatible endpoint and API key (Qwen, Zhipu GLM, Kimi, MiniMax, Hunyuan, DeepSeek presets). Tap **AI ideas** to get a scene critique and 3 step-by-step photo ideas with camera-move guidance. UI and AI output follow the app language (Simplified Chinese / English). |
| **Gallery & system** | Swipeable viewer, share, EXIF details, delete, video import; handles IMAGE_CAPTURE / VIDEO_CAPTURE intents and launcher shortcuts. |

## How to use

### 3D photo
1. Open a photo in the gallery or viewer
2. Tap the 3D icon in the top bar to open the full-screen SBS viewer
3. Drag **Parallax** to tune depth, tap **Swap L/R** to switch between parallel and cross-eye viewing
4. Tap **Save SBS** to keep the side-by-side image; tap the image to hide/show text and sliders

### Motion photo + 3D motion
1. Switch the camera to **Motion** mode and press the shutter to record a ~1.5 s clip plus cover
2. **Long-press** the motion photo in the viewer to play; it returns to the still when done
3. Tap the 3D icon to render a 3D SBS motion photo with the GPU shader
4. The result is saved as SBS_MV_*.jpg — long-press to play the 3D version

### Long video import + 3D SBS
1. Open the gallery and tap **Import video**, then choose a video in the system picker
2. The video is copied to DCIM/CustomCamera and opened in the viewer
3. Tap the 3D icon; export starts in the background
4. The notification shows progress and offers **Cancel**; backgrounding or locking the screen keeps it running
5. Tap the completion notification to view; the result is saved as SBS_VID_*.mp4 in the gallery

### Parallel / cross-eye tips
- On a phone, **cross-eye** is usually easier for SBS pairs; tap **Swap L/R** and cross your eyes to fuse the middle
- Parallel viewing works best with a VR viewer or on a tablet / landscape screen
- Start with 1%–2% parallax; stronger values can cause ghosting or eye strain
- Long-video 3D defaults to about 960 px per eye at 24 fps; output size grows with duration

## Technical highlights

- **CameraX 1.6 + Camera2 interop** — physical lens selection, equivalent focal lengths, Pro mode, dual picture-in-picture video
- **On-device AI** — ML Kit face / object / pose detection, scene classification and burst scoring, offline by default
- **GPU 3D pipeline** — OpenGL ES fragment shader for left/right parallax, MediaCodec hardware encoding and MediaMuxer muxing
- **Sequential long-video decode** — MediaExtractor + MediaCodec instead of per-frame seeking; compressed audio is copied directly
- **Background processing** — foreground service with an ongoing progress notification; Android 13+ notification permission supported
- **Local-first** — photos, videos, motion photos and 3D exports stay on-device; cloud AI is off by default

## Architecture

```
app/src/main/java/com/customcamera/app/
├── camera/      CameraController (CameraX session owner) + state/event models
├── coach/       Framing coach, reference matching, burst scoring, scene/looks,
│                cloud AI client, step checker and camera-move logic
│   └── stereo/  Naked-eye 3D generation, GPU video SBS export and background service
├── ui/          CameraActivity, CoachOverlayView and custom views
├── gallery/     Gallery, viewer, motion photos, photo editor and video import
├── settings/    AppSettings, language, cloud provider settings
├── scan/        QR/barcode result presentation and actions
└── util/        Decoding, EXIF, location, shortcuts, feedback
```

Reference preset images live in `app/src/main/assets/presets/`. Cloud AI is off until configured; API keys are stored locally in app preferences.

## Building

Requirements: JDK 17+, Android SDK with platform 36.

```bash
./gradlew :app:assembleDebug            # debug APK (applicationId tribixbite.customcamera.debug)
./gradlew :app:testDebugUnitTest        # JVM unit tests (265 tests)
./gradlew :app:lintDebug
./gradlew :app:assembleStaging          # R8-shrunk build
./gradlew :app:assembleRelease          # signed with keystore.properties, else unsigned
```

On-device tests:

```bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w tribixbite.customcamera.debug.test/androidx.test.runner.AndroidJUnitRunner
```

## Known limitations

- Single-image pseudo-3D is not true stereo capture; fast motion or heavy occlusion can stretch edges slightly
- Portrait distance is a monocular estimate (face size + equivalent focal length), roughly ±20%; profiles or occlusion can drift
- Whether the system gallery treats a motion photo as a native live photo depends on the OEM gallery; in-app long-press playback is guaranteed
- Long-video speed depends on device decode/encode performance; a task stops if the system kills the app process
- Video 3D currently uses a fixed default parallax; there is no video parallax slider yet

## Privacy

See [PRIVACY.md](PRIVACY.md). Photos, videos, motion photos, 3D exports and background processing stay on the device; imported videos are only copied to the local album. The optional cloud AI only sends a downscaled frame when you tap the AI action, directly to the provider you configured.

## License

MIT — see [LICENSE](LICENSE). Based on the open-source CustomCamera project.
