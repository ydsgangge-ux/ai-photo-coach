**简体中文** | [English](README_EN.md)

# AI Photo Coach（AI 摄影教练）

一款会实时指导你拍照的 Android 相机应用：实时检查构图、匹配参考姿势、从连拍中挑出最佳一张、按场景推荐色彩滤镜，并可选接入 OpenAI 兼容的视觉大模型，给出拍摄建议和拍摄灵感。基于 Kotlin、CameraX 1.6、Camera2 interop 和 Material 3 构建。

<p align="center">
  <img src="docs/screenshots/hero.jpg" alt="AI Photo Coach 功能总览" width="100%">
</p>

## 界面预览

> 以下为基于内置预设素材渲染的功能示意图，用于展示主要卖点，实际界面以安装后的 APK 为准。

<table>
  <tr>
    <td width="33%" align="center"><img src="docs/screenshots/01-ai-coach.jpg" alt="AI 构图教练"><br><b>AI 构图教练</b><br>实时评分、主体位置、光线与移动引导</td>
    <td width="33%" align="center"><img src="docs/screenshots/02-lens-coach.jpg" alt="人像镜头与光线教练"><br><b>人像镜头 + 光线教练</b><br>全身 / 半身 / 特写，推荐焦段与补光</td>
    <td width="33%" align="center"><img src="docs/screenshots/03-presets.jpg" alt="17 张人像姿势预设"><br><b>17 张人像 / 姿势预设</b><br>选图后叠加轮廓与目标框实时匹配</td>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="docs/screenshots/04-stereo-3d.jpg" alt="裸眼 3D 并排图"><br><b>裸眼 3D 并排图</b><br>单张照片生成 SBS 视差图，可调强度</td>
    <td width="33%" align="center"><img src="docs/screenshots/05-motion-photo.jpg" alt="动态照片与 3D 动态"><br><b>动态照片 + 3D 动态</b><br>1.5 秒微动长按播放，GPU 生成 3D 动态</td>
    <td width="33%" align="center"><img src="docs/screenshots/06-cloud-ai.jpg" alt="云端 AI 灵感"><br><b>云端 AI 灵感</b><br>场景点评 + 3 个分步拍摄灵感</td>
  </tr>
</table>

## 功能特性

| 模块 | 功能说明 |
| --- | --- |
| **相机** | 拍照、录像、专业模式（手动 ISO / 快门 / 白平衡 / 对焦）、扫码、设备支持时的夜景与人像模式，以及前后双摄画中画视频。支持连拍、闪光灯 / 屏幕补光、HDR / Ultra HDR、3:4 / 9:16 / 1:1 画幅、RAW（DNG）、网格、水平仪、直方图、峰值对焦、定时拍摄和音量键快门。 |
| **AI 构图教练** | 端侧 ML Kit 实时分析，显示构图评分、主体位置、地平线水平度，并用箭头引导移动和变焦。 |
| **人像镜头与光线教练** | 可选择全身 / 半身 / 特写，结合估算距离、背景情况和光线方向推荐镜头（超广角 / 主摄 / 长焦），提示是否需要补光，并可一键切到推荐焦段。 |
| **无级变焦轮盘** | 取景页横向刻度轮盘，连续拖动无级变焦，保留固定倍数按钮和双指缩放。 |
| **裸眼 3D 并排图** | 单张照片生成左右并排伪 3D 图，自动识别人脸做前景视差偏移，支持调视差、切换左右和保存 SBS 图片。 |
| **动态照片与 3D 动态** | 按一次快门同时记录 1.5 秒微动与封面，保存为一张动态照片，查看器长按播放；动态照片可一键用 GPU shader 生成 3D 并排动态照片。 |
| **参考图匹配** | 可从相册选图，或使用内置 **17 张人像 / 姿势预设**；实时叠加半透明轮廓和目标框，给出匹配度评分并引导你站到正确位置。 |
| **连拍最佳选片** | 按住快门连拍，自动按清晰度、睁眼、微笑等维度打分，推荐最佳一张。 |
| **场景与滤镜** | 端侧识别拍摄场景并推荐色调；编辑器内置 **22 款色彩滤镜**，支持强度调节、按住对比原图、裁剪 / 旋转 / 镜像。 |
| **云端 AI（可选）** | 可自行配置 OpenAI 兼容接口和 API Key（内置通义千问、智谱 GLM、Kimi、MiniMax、混元、DeepSeek 等预设）。点击「AI 灵感」获取场景点评和 3 个分步骤拍摄灵感，并带镜头移动引导。界面语言跟随 App 语言。 |
| **相册与系统集成** | 支持滑动查看、分享、EXIF 信息、删除；兼容 IMAGE_CAPTURE / VIDEO_CAPTURE 调用和桌面快捷方式。 |

## 项目结构

\`\`\`
app/src/main/java/com/customcamera/app/
├── camera/      CameraController（CameraX 会话管理）+ 状态/事件模型
├── coach/       构图教练、参考图匹配、连拍评分、场景/滤镜、
│                云端 AI 客户端、步骤检查与镜头移动逻辑
├── ui/          CameraActivity、CoachOverlayView 及自定义视图
├── gallery/     相册、查看器、照片编辑器（裁剪 / 滤镜）与保存
├── settings/    AppSettings、语言、云端 AI 服务商设置
├── scan/        二维码 / 条形码结果展示与操作
└── util/        图片解码、EXIF、定位、快捷方式、拍摄反馈
\`\`\`

参考图预设位于 \`app/src/main/assets/presets/\`。云端 AI 默认关闭，配置后才会启用；API Key 只保存在本机应用设置中。

## 构建方式

环境要求：JDK 17+、Android SDK（platform 36）。

\`\`\`bash
./gradlew :app:assembleDebug            # 调试 APK（applicationId 为 tribixbite.customcamera.debug）
./gradlew :app:testDebugUnitTest        # JVM 单元测试
./gradlew :app:lintDebug
./gradlew :app:assembleStaging          # R8 压缩构建
./gradlew :app:assembleRelease          # 有 keystore.properties 则签名，否则输出未签名包
\`\`\`

真机测试：

\`\`\`bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w tribixbite.customcamera.debug.test/androidx.test.runner.AndroidJUnitRunner
\`\`\`

## 隐私说明

详见 [PRIVACY.md](PRIVACY.md)。照片只保存在本机；可选的云端 AI 只在你主动点击 AI 功能时，将一张压缩后的画面直接发送给你自己配置的服务商。

## 开源协议

MIT，详见 [LICENSE](LICENSE)。项目基于开源项目 CustomCamera。
