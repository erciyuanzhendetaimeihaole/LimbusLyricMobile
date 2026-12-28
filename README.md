# LimbusLyricMobile

> **《边狱巴士》风格安卓端歌词演出器** — 基于桌面端开源项目 **[YouRanCoder/LimbusLyricSimulator](https://github.com/YouRanCoder/LimbusLyricSimulator)**（`v3.1.0`）二次开发移植到 Android 平台，并新增 **网易云 YRC 真·逐字歌词**、**Bilibili 视频字幕演出**、**RGB 自定义调色盘与按曲目专属配色预设**、**关键词变色 / 对唱变色** 与 **空中滞留旧句 & 消散速度可调** 等功能。
>
> **开发说明**：本安卓移植版代码与文档由用户提出需求并借助 **AI 辅助制作（Vibe Coding）** 完成，已在真机环境下迭代验证，欢迎提交 Issue 或 PR 共同改进。

## 原作者与致谢

本项目严格遵循 **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)** 开源协议，特此标明上游与灵感来源：

- **直接移植上游**：[YouRanCoder/LimbusLyricSimulator](https://github.com/YouRanCoder/LimbusLyricSimulator)（GPL-3.0）— 本项目完整移植了其 Limbus 风格演出渲染逻辑、配色预设、中英文自动判定与双语合并机制，并沿用了仓库内置字体（`SourceHanSansSC-Bold-2.otf`、`Mikodacs-1.otf`）。
- **原始灵感来源**：[TempuraYMY0728/Limbus-Like-Lyric-Simulator](https://github.com/TempuraYMY0728/Limbus-Like-Lyric-Simulator)（感谢 [Tempura3](https://space.bilibili.com/3546955957406045) 开源的歌词演出方案）。
- **功能思路参考**：[newnew114514/LimbusLyric](https://github.com/newnew114514/LimbusLyric)（GPL-3.0，参考了网易云 YRC 真逐字时间轴思路）。

---

## 主要功能

### 1. 网易云音乐全局悬浮演出（免登录）
- 通过 Android 标准「通知使用权（`NotificationListenerService`）+ 媒体会话（`MediaSession`）」实时读取歌名、歌手、播放/暂停状态与毫秒级进度。
- **优先支持网易云 YRC 真·逐字歌词**（按每个词/字的真实毫秒时间轴卡点弹出），无 YRC 时自动回退标准 LRC。
- 支持中英双语同时演出 / 仅原词 / 仅翻译、暂停隐藏歌词、过滤作词/编曲信息、跳过 Inst 伴奏、演出延迟微调（±5 秒）。

### 2. Bilibili 视频字幕演出（支持扫码与 Cookie 登录）
- 支持粘贴任意 B 站视频链接、`b23.tv` 短链或 `BV`/`av` 号，也支持在 B 站 App 中点击「分享」直接唤起本应用。
- 内置 **B 站扫码登录**（纯 Java 二维码生成，Cookie 仅保存在本机私有存储）与 **手动粘贴 Cookie（SESSDATA）**，配合 WBI 签名拉取视频 CC / AI 字幕，并支持双轨道合并为中英双语。
- 提供三种演出模式：
  1. **视频 + 字幕演出**：App 内置全屏视频舞台，30ms 级同步叠加 Limbus 字幕。
  2. **纯舞台计时演出**：纯黑背景独立舞台，自带播放/暂停/进度条/横竖屏/延迟微调。
  3. **悬浮窗联动模式**：加载字幕后切回官方 B 站 App 播放，全局悬浮窗联动播放状态与进度，通知栏支持快捷暂停与 ±0.5s 微调。

### 3. Limbus 演出引擎与自定义外观
- 逐字显现、字符微颤、随机落点与倾角、碰撞规避、3D 透视变换、中文阴影 / 英文描边自动按句判定、外发光、残影上升淡出。
- **空中滞留旧句数（0 ~ 4 句）与消散速度可调**：例如设为 `1` 句时，播到第 3 句时浮在空中的第 1 句才开始上升消散。
- **关键词变色特效**（可自定义规则，命中自动切换配色）与 **对唱变色模式**（自动识别括号和声/角色前缀或逐句交替双色）。
- **RGB 调色盘自定义字幕颜色 & 按曲目分项保存预设**：支持通过 2D 触控色盘、R/G/B 滑块与 `#RRGGBB` 十六进制色值分别自定义文字色、阴影/描边色与外发光色；可将当前配色按歌名或 B 站视频标题分项保存，播到对应曲目时自动切换专属配色。
- 内置 **通用 / 心碎 / 指令** 三套预设配色及 **思源黑体 Bold / Mikodacs** 字体。

---

## 安装与使用

1. 前往本仓库的 **[Releases](../../releases/latest)** 下载最新 `LimbusLyricMobile-v*.apk` 安装（要求 Android 8.0 / API 26 及以上）。
2. 打开 App，在「网易云」页授予 **悬浮窗权限** 与 **通知使用权**，点击「启动网易云悬浮窗」即可在听歌时自动演出。
3. 如需演出 B 站视频 AI/CC 字幕，在「B站字幕」页扫码登录或粘贴 `SESSDATA` 后，粘贴视频链接即可解析。

---

## 从源码编译（零 Gradle，极速构建）

本项目使用纯 Android SDK Java 源码，不依赖庞大的 Gradle 构建系统，在 Linux 或 Android（Termux / AGY）上只需安装 `openjdk-21`、`aapt2`、`d8`、`apksigner` 及 `android-34.jar`，执行：

```bash
bash android-app/build_apk.sh
```

即可在十几秒内完成资源编译、Java 编译、DEX 转换、Android 11+ `resources.arsc` 4 字节对齐及 APK v2/v3 签名。

---

## 开源协议

本项目基于 **[GNU General Public License v3.0](LICENSE)** 开源。任何二次分发或修改请同样遵守 GPL-3.0 协议并保留原作者署名。
