# 📷 SonyTransfer（索尼相机快传）

[English](README.md) | **简体中文**

**轻量、Material You 风格的开源安卓应用，用于通过 Wi-Fi（PTP/IP）从索尼相机传输照片、`.ARW` 原片与大体积视频。**

专为替代在部分安卓系统上切后台易闪退的索尼官方 **Imaging Edge Mobile (IEM)** 而打造。主安装包仅约 **2.8 MB**，核心代码保持模块化与洁净，欢迎直接参考或复用。

---

## ✨ 核心特性

- 🎨 **Material You (Material 3)** — 支持 Android 12+ 动态取色、浅色 / 深色 / 跟随系统主题与 Edge-to-Edge 全面屏
- 🌍 **多语言支持** — 默认跟随系统语言，支持 **简体中文 / 繁體中文 / English / 日本語** 应用内一键切换
- 📱 **应用内扫码 & 静默自动直连** — 扫码（支持索尼 `W01:` 与标准 `WIFI:` 二维码）保存凭证；靠近热点自动连接，断开后自动释放相机 Wi-Fi 恢复手机正常上网
- 🖼️ **离线「照片」管理页与大图预览** — 底部三栏导航（传输 / 照片 / 设置），支持切换当前下载目录与设备相册、双指缩放（1x–5x）、完整拍摄参数 EXIF 面板、横竖屏自适应保留浏览状态，以及兼容 Android 10–15 Scoped Storage 的安全删图（同步刷新去重状态）
- 🧩 **按需下载的可选解码扩展包（保持主包极简）** — 可在 **设置 → 扩展包与下载源** 自由下载与一键卸载，支持 **官方源 (`codecs-v1`) / 加速镜像 / 自建静态服务器源**（内置测速，主程序固化 SHA-256 防篡改校验）：
  - **视频增强解码包 (`libmpv` + FFmpeg)** — 应用内播放老手机硬件解不了的索尼 4K XAVC S（H.264 / 10-bit HEVC）与 `twos` LPCM 无损音轨，支持硬/软解切换、双击快进退 ±10 秒、进度拖拽
  - **RAW 高清解析包 (`LibRaw`)** — 渐进式完整 Bayer 解马赛克与方向回正，双指放大检视 `.ARW` 真实传感器锐度（替代 1.7 MP 内嵌 JPEG）
- 📅 **按拍摄日期分组 & 智能筛选** — 支持按日全选/反选、格式筛选（全部 / 未传 / JPG / RAW / 视频）、一键选中未下载项目
- ✅ **双层去重与预览缓存秒存** — 自动比对下载历史与目标目录对已传项目柔暗标记；全屏预览过的 JPG 与 `.ARW` 原片在传输时校验尺寸一致后直接从缓存秒存进相册，免去二次 Wi-Fi 传输
- 🚀 **64 KB 恒定内存真流式传输** — 实机验证 1.77 GB 4K 视频零 OOM，协议层支持 >4 GB 多包拼接与 64 位体积查询；前台服务 + WakeLock/WifiLock 保活，防误触取消与 12 秒断流自动重连
- 📁 **灵活保存路径** — 默认 `DCIM/SonyTransfer`（完整保留原拍摄时间 `DATE_TAKEN`），可选 `Pictures/SonyTransfer`、`DCIM/Camera`、按 `YYYY-MM-DD` 建子目录或任意 SAF 自定义目录

---

## 📱 支持的相机机型

适用在 **「发送到智能手机」** 模式下开放 **PTP/IP（ISO 15740，TCP 15740 端口）** 的索尼相机：

- **已实机验证：**
  - **ZV-E10**（初代，固件 v2.02）— 主力开发与测试机型
- **同协议预计兼容（PTP/IP 15740 端口，欢迎实机反馈）：**
  - Imaging Edge Mobile 时期支持 PTP/IP 的机型：ZV-1、α6100 / α6400 / α6600、α7C、α7 III（升级固件后）/ α7R IV / α7S III、α9 II、RX100 VII 等
- **暂不支持：**
  - 仅支持旧版 HTTP / UPnP 接口（`10000` / `64321` 端口）而未开放 `15740` PTP/IP 端口的老款索尼相机（如 α6000、α6300、α7 / α7 II、早期 RX100 系列等）

> **使用提示：**
> - **自动连 Wi-Fi 关键注意**：如果你以前曾在手机 **系统 WLAN 设置** 里手动连过并保存过相机的 `DIRECT-...` 热点，请先在系统设置里**忘记/取消保存该网络**，再通过本 App 扫码添加，即可每次打开自动静默直连。
> - **新款机型**：ZV-E10 II 等直接支持索尼 Creators' App 的新相机通常无需本工具。

---

## 🏗️ 项目模块结构

核心子系统彼此解耦，方便二次开发或单独复用：

- `app/src/main/java/com/fimagena/libptp/` — 源码集成并魔改的纯 Java PTP/IP 协议栈（64 KB Socket 直写文件流、>4 GB 多包拼接、`StartData` 未知长度与并发中断取消）
- `ptp/SonyCameraClient.kt` — 优先级调度的 PTP/IP 客户端、索尼 `0xD8B1` 正向缩略图及 64 位体积查询
- `ptp/ExifHelper.kt` — JPEG & `.ARW` EXIF 读取与内嵌预览提取
- `wifi/SonyQrParser.kt` & `wifi/CameraWifiManager.kt` — `W01:` / `WIFI:` 二维码解析、`WifiNetworkSpecifier` 直连与退出自动释放网络
- `storage/MediaSaver.kt` & `DownloadHistoryStore.kt` & `PendingQueueStore.kt` — MediaStore/SAF 流式保存、写前去重防改名与断点队列记忆
- `service/DownloadForegroundService.kt` — 传输前台保活通知栏
- `local/` — 独立离线本地照片管理引擎（`LocalGalleryViewModel`、`LocalMediaRepository`、`LocalMediaModels`）
- `codec/` — 可选扩展包管理器与动态加载引擎（`CodecPackManager`、`NativePackLoader`、`RawDecoderEngine`、`MpvPlayerController`、`CodecViewModel`）
- `ui/` — 全套 Material You 页面（首页、扫码、相机相册、本地相册、图片/RAW 查看器、内置播放器、扩展包管理、传输队列、设置）

---

## 🧩 自建扩展包镜像（可选）

如果希望用自己的 Nginx / OSS / CDN 为扩展包提供高速静态下载源，可在本地或 CI 生成全套 16 KB 对齐扩展包与清单文件：

```bash
python3 scripts/build_codec_packs.py --out ./dist/codecs
```

然后将生成的全部 `.zip` 与 `manifest.json` 原样上传到静态 Web 目录，在 App 内 **设置 → 扩展包与下载源 → 自建/自定义源** 填入目录 URL 即可（主程序仍会按内置 SHA-256 强制校验，防篡改）。

---

## 🛠️ 本地构建

```bash
# 运行全部 JVM 单元测试
./gradlew testDebugUnitTest

# 编译 Debug APK
./gradlew assembleDebug

# 编译正式签名版 Release APK（需在根目录配置未跟踪的 keystore.properties）
./gradlew assembleRelease
```

---

## 📄 开源协议与第三方声明

- 本项目第一方应用代码采用 **MIT License**（见 [LICENSE](LICENSE)）。
- 完整第三方开源组件说明见 [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)：
  - **[Fimagena/libptp](https://github.com/Fimagena/libptp)** — **LGPL-2.1-or-later**（见 [libptp-LGPL-2.1.txt](libptp-LGPL-2.1.txt)）
  - **[AndroidLibRaw](https://github.com/dburckh/AndroidLibRaw)** / **[LibRaw](https://github.com/LibRaw/LibRaw)** — **LGPL-2.1**（可选 `raw_libraw` 扩展包及 JNI 桥接）
  - **[libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android)** — `MPVLib.kt` 桥接源码为 **MIT**；按需下载的 `video_mpv` 二进制包因链接 GPL `FFmpeg` 而适用 **GPL-3.0-or-later**（组合运行时整体遵循 GPL-3.0-or-later）
