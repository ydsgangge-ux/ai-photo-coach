[简体中文](README.md) | **English**

# AI Photo Coach

An Android camera app that acts as a real-time photography coach: it checks your
framing, matches reference poses, picks the best shot from a burst, suggests
scene-aware color looks, and can call an optional OpenAI-compatible vision model
for shot advice and photo ideas. Built with Kotlin, CameraX 1.6, Camera2 interop
and Material 3.

<p align="center">
  <img src="docs/screenshots/hero.jpg" alt="AI Photo Coach overview" width="100%">
</p>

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
</table>

## Features

| Area | What you get |
| --- | --- |
| **Camera** | Photo, Video, Pro (manual ISO / shutter / white balance / focus), QR scan, Night and Portrait where the device supports CameraX Extensions, plus Dual front + back picture-in-picture video. Burst capture, flash / screen flash, HDR / Ultra HDR, 3:4 / 9:16 / 1:1 aspect presets, RAW (DNG), grids, level, histogram, focus peaking, self-timer and volume-key shutter. |
| **AI composition coach** | On-device ML Kit analysis with live framing scores, subject placement, horizon level and move/zoom arrows. |
| **Portrait lens & light coach** | Pick full body / half body / close-up; the app estimates distance, reads the background and light direction, recommends ultra-wide / main / tele, says whether fill light is needed, and can switch to the suggested zoom in one tap. |
| **Continuous zoom wheel** | Horizontal ruler wheel for stepless zoom, while keeping the preset chips and pinch-to-zoom. |
| **Naked-eye 3D SBS** | Turns one photo into a side-by-side pseudo-stereo image with face-anchored foreground parallax, adjustable strength, L/R swap and SBS saving. |
| **Motion photo & 3D motion** | One shutter press records a 1.5 s clip plus a cover still as a single motion photo; long-press to play in the viewer, and export a GPU-shader 3D SBS motion photo in one tap. |
| **Reference matching** | Pick a reference photo from the gallery or from **17 built-in portrait/pose presets**; the app overlays a silhouette and target box, scores how closely you match, and guides you into place. |
| **Burst best-shot** | Hold the shutter to capture a burst; the app scores sharpness, open eyes and smiles, then recommends the best frame. |
| **Scene & looks** | On-device scene detection recommends a color look; the editor includes **22 color looks**, strength control, before/after compare and crop/rotate/flip. |
| **Cloud AI (optional)** | Bring your own OpenAI-compatible endpoint and API key (Qwen, Zhipu GLM, Kimi, MiniMax, Hunyuan, DeepSeek presets). Tap **AI ideas** to get a scene critique and 3 step-by-step photo ideas with camera-move guidance. The UI language follows the app language. |
| **Gallery & system** | Swipeable viewer, share, EXIF details, delete; handles IMAGE_CAPTURE / VIDEO_CAPTURE intents and launcher shortcuts. |

## Architecture

\`\`\`
app/src/main/java/com/customcamera/app/
├── camera/      CameraController (CameraX session owner) + state/event models
├── coach/       Framing coach, reference matching, burst scoring, scene/looks,
│                cloud AI client, step checker and camera-move logic
├── ui/          CameraActivity, CoachOverlayView and custom views
├── gallery/     Gallery, viewer, photo editor (crop, looks) and saver
├── settings/    AppSettings, language, cloud provider settings
├── scan/        QR/barcode result presentation and actions
└── util/        Decoding, EXIF, location, shortcuts, feedback
\`\`\`

Reference preset images live in \`app/src/main/assets/presets/\`. Cloud AI is off
until configured; API keys are stored locally in app preferences.

## Building

Requirements: JDK 17+, Android SDK with platform 36.

\`\`\`bash
./gradlew :app:assembleDebug            # debug APK (applicationId tribixbite.customcamera.debug)
./gradlew :app:testDebugUnitTest        # JVM unit tests
./gradlew :app:lintDebug
./gradlew :app:assembleStaging          # R8-shrunk build
./gradlew :app:assembleRelease          # signed with keystore.properties, else unsigned
\`\`\`

On-device tests:

\`\`\`bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w tribixbite.customcamera.debug.test/androidx.test.runner.AndroidJUnitRunner
\`\`\`

## Privacy

See [PRIVACY.md](PRIVACY.md). Photos stay on the device; the optional cloud AI
only sends a downscaled frame when you tap the AI action, directly to the
provider you configured.

## License

MIT — see [LICENSE](LICENSE). Based on the open-source CustomCamera project.
