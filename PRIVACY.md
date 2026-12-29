# AI Photo Coach Privacy Policy

_Last updated: 30 December 2026_

AI Photo Coach ("the app") is a camera app for Android. In short: **photos stay
on your device, and the app only contacts the internet if you configure the
optional cloud AI feature.**

## What stays on your device

| Data | Where it goes | Why |
| --- | --- | --- |
| Photos and videos you take | Your device's shared storage, \`DCIM/CustomCamera\` | So they appear in your gallery |
| Location (only if you turn on **Save location**) | Written into the photo's EXIF / video metadata on your device | Geotagging your own captures |
| App settings and cloud API key | App-private storage | Remembering preferences and calling your chosen AI provider |
| QR / barcode contents | Processed in memory on the device; never stored | Showing the scan result |

## Optional cloud AI

The cloud AI feature is **off by default**. If you enter an API key and model in
Settings and tap an AI action (AI advice / AI ideas), the app sends one
downscaled camera frame and a short on-device scene description directly to the
OpenAI-compatible provider **you configured** (for example DashScope, Zhipu,
Moonshot, MiniMax, Tencent Hunyuan or DeepSeek). The request is authenticated
with your own API key and goes straight to that provider; the developer does not
operate a server and receives no data. If you never configure this feature, the
app sends nothing.

## No ads, analytics or accounts

There are no ads, analytics, crash reporters, accounts or sign-ins. The
developer receives no information about you or how you use the app.

## Permissions

| Permission | When it is requested | Used for |
| --- | --- | --- |
| Camera | On first launch | Viewfinder, photos, videos, QR scanning |
| Microphone | First time you record video with sound | Video audio (you can record without it) |
| Location | Only when you enable **Save location** | Geotagging captures |
| Internet | Normal permission, only used by optional cloud AI | Calling the AI provider you configured |
| Storage (Android 9 and lower only) | On first launch on those versions | Saving to \`DCIM/CustomCamera\` |

## Third-party components

QR/barcode scanning uses ZXing (Apache-2.0). On-device framing, face, pose and
object analysis use Google ML Kit (on-device models). Cloud AI is optional and
provided by the third-party endpoint you choose under its own terms.

## Children

The app does not collect personal information from anyone, including children.

## Changes

Updates to this policy are published in this file in the app's source
repository: <https://github.com/ydsgangge-ux/ai-photo-coach/blob/main/PRIVACY.md>.

## Contact

Questions: open an issue at <https://github.com/ydsgangge-ux/ai-photo-coach/issues>.
