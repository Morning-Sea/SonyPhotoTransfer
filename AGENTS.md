# AGENTS.md — SonyPhotoTransfer 项目AI协作指南

> 本文档写给后续接手本项目的 AI Agent / 开发者，便于快速理解项目背景、踩坑历程和维护要点。

---

## 1. 项目概述

**SonyPhotoTransfer** 是一款第三方 Android App，用于通过 Wi-Fi 从索尼 ZV-E10（初代，固件 v2.02）传输照片和视频到安卓手机。

### 为什么要做它？
- 索尼官方 **Imaging Edge Mobile (IEM)** 在 ColorOS / HyperOS 上有严重 Bug：切后台即闪退，无法稳定传图。
- 用户旅行在外，只有相机 + 手机 + USB 线（无 OTG），需要一款极简、稳定的 Wi-Fi 传图工具。
- 项目全程通过 GitHub Actions 自动编译 APK，实机迭代验证。

### 已实现能力
- 自动发现相机 Wi-Fi（通过 DHCP 网关）
- PTP/IP 协议直连相机 15740 端口
- 列出所有照片 / RAW / 视频
- 显示缩略图
- 按拍摄时间从新到旧排序
- 多选下载到 DCIM/SonyTransfer
- **大文件流式下载**：2GB+ 视频也能下，不会 OOM

---

## 2. 协议踩坑历程（非常重要）

### 2.1 尝试一：JSON-RPC（端口 10000）
索尼老款相机的 Camera Remote API 走 JSON-RPC + HTTP。
**失败**：ZV-E10 在“发送到智能手机”模式下 10000 端口未开启。

### 2.2 尝试二：SOAP / UPnP（端口 64321）
端口确实开着，返回了 `DigitalImagingDesc.xml`。
**失败**：所有 SOAP 控制端点（如 `/upnp/control/ContentDirectory`）都返回 404，控制接口已被新固件架空。

### 2.3 最终方案：PTP/IP（端口 15740）
从 XML 中深挖出关键线索：
- `X_ServerVersion=3.00`
- `X_PTP_Versions=3.00`
- `X_PTP_PairingNecessity=Unnecessary`（无需配对）

确认 ZV-E10 新固件将“发送到智能手机”底层协议换成了 **PTP/IP (ISO 15740)**，端口 **15740**。

于是把项目从 HTTP/OkHttp/Coil 彻底重构为 PTP/IP 二进制协议。

---

## 3. 核心技术与架构

### 3.1 技术栈
- Kotlin
- Jetpack Compose + Material 3
- libptp（Java 库，直接复制源码集成，路径 `app/src/main/java/com/fimagena/libptp/`）
- GitHub Actions CI 自动编译 APK

### 3.2 关键文件（v2.0 模块化结构）

| 文件 | 职责 |
|------|------|
| `ptp/SonyCameraClient.kt` | PTP/IP 连接、优先级调度、列目录、流式下载、预览下载、缩略图 |
| `ptp/ExifHelper.kt` | JPEG & Sony `.ARW` EXIF 读取 + ARW 内嵌高清预览提取与方向旋转 |
| `wifi/SonyQrParser.kt` | 索尼 `W01:` 与标准 `WIFI:` 二维码解析 |
| `wifi/CameraWifiManager.kt` | `WifiNetworkSpecifier` 直连、附近热点探测、断开自动释放相机 Wi-Fi |
| `storage/MediaSaver.kt` | MediaStore + SAF 统一流式保存、`DATE_TAKEN` 写入、失败清理与目标目录扫描 |
| `storage/DownloadHistoryStore.kt` | 双层下载去重指纹库（文件名+大小+拍摄时间） |
| `storage/SavedCameraStore.kt` | 已保存相机 Wi-Fi 凭证管理 |
| `storage/PendingQueueStore.kt` | 未完成传输队列持久化（断连/重开后一键续传） |
| `storage/AppPreferences.kt` | 设置项持久化（路径/日期子目录/自动连相机/主题/动态取色/语言） |
| `service/DownloadForegroundService.kt` | 传输前台保活服务、通知栏实时速度/ETA、WakeLock + WifiLock |
| `transfer/TransferMetrics.kt` | EWMA 速度/ETA 计算器、按日期分组与多选逻辑 |
| `util/PermissionHelper.kt` | 权限快照与主动申请入口（含 OEM 忽略电池优化/完全后台行为弹窗） |
| `CameraViewModel.kt` | 核心状态机、12s 断流看门狗、3 次自动重连、防误触取消与 JPEG/RAW 预览缓存复用 |
| `local/LocalGalleryViewModel.kt` & `LocalMediaRepository.kt` | 独立离线本地照片管理引擎（下载目录/整机相册切换、Scoped Storage 安全删图与同步去重） |
| `codec/` (`CodecCatalog`, `CodecPackManager`, `NativePackLoader`, `RawDecoderEngine`, `MpvPlayerController`, `CodecViewModel`) | 按需下载的可选扩展包（视频 `libmpv` + RAW `LibRaw`）、多源/自建源切换、固化 SHA-256 校验与只读动态加载 |
| `MainActivity.kt` & `ui/` | Material You (M3) 全套页面（底部导航、首页、扫码、分组相册、本地照片页、大图 EXIF/RAW 预览、内置视频播放器、扩展包管理页、传输队列、设置） |
| `scripts/build_codec_packs.py` & `THIRD_PARTY_LICENSES.md` | 确定性 16 KB 对齐扩展包打包工具、`manifest.json` 生成器与第三方开源合规清单 |
| `DataBuffer.java` | libptp 数据缓冲，**0 字节预分配 + streaming 模式统计** |
| `PtpIpPacket.java` | libptp 封包/解包，**64 KB Socket 直写文件流、>4 GB 多包支持** |
| `PtpIpSession.java` | libptp 会话层，**流式接收、未知长度 `StartData`、安全取消中断改造点** |
| `TcpConnection.java` | libptp TCP 层，**8s 连接超时 + close() 强制关闭 Socket** |
| `PtpSession.java` | libptp 高层 API，`getObjectToStream()`、`getObjectPropValue()` |
| `PtpTransport.java` | 接口层，带 `OutputStream` 的 executeTransaction |

### 3.3 PTP/IP 连接流程
```
手机连相机 Wi-Fi
  → 读 DHCP 网关（通常是 192.168.122.1）
  → PTP/IP connect 到 192.168.122.1:15740
  → openSession()
  → getStorageIDs()
  → getObjectHandles(storageId)  // 不过滤格式，拿全部
  → 对每个 handle 调 getObjectInfo() 获取文件名、大小、拍摄时间、格式码
  → sortByDescending { captureDate }
```

### 3.4 下载流程
```
用户选择项目
  → getObjectSize() 获取总大小
  → MediaSaver.openOutputStream() 打开 MediaStore 输出流
  → PtpSession.getObjectToStream(handle, outputStream, listener)
       → DataBuffer 启用 streaming 模式
       → PTP/IP 每个数据包直接写入文件流
  → finalizePendingUri() 标记下载完成
```

---

## 4. 流式下载改造详解（64 KB 恒定内存 + >4 GB 支持）

这是本项目最核心、最困难的改动。原始 libptp 的 `getObject()` 会把整个文件读进内存再返回 `byte[]`，且 `DataBuffer`/`LoadStatus` 使用 32 位 `int` 预分配与计数，对大视频必然 OOM 或溢出。

### 改造点 1：Socket 层直接 64 KB 分块落盘（`PtpIpPacket.readPacket()`）
- 新增 `PtpIpPacket.StreamTarget(txId, outputStream)`，在读取 `PKT_Data` / `PKT_EndData` 时用固定 `byte[65536]` 缓冲区从 Socket 直接写入 `OutputStream`，不再把单包 payload 读进堆内存
- 包长度与已读取字节全链路使用 `long`（单包最高支持 4 GB，超出 4 GB 时多 `PKT_Data` 包自动拼接）
- 进度回调每 ≥128 KB 或 ≥250 ms 节流上报，并在 `TcpConnection` 中通过非阻塞 `offer()` 投递及刷新活动时间戳

### 改造点 2：`DataBuffer` 0 字节预分配与 streaming 模式
- 新增 `enableStreaming(OutputStream)` 与 `recordStreamedBytes(long)`
- streaming 模式下 `mOut = null`、`readObject()` 直接返回空数组
- `writeUInt64()` / `readUInt64()` 完整支持 64 位无符号整数（如 10 GB 级 `StartData` 长度）

### 改造点 3：`PtpIpSession` 流式接管与未知长度 `StartData`
- `StartData` 到达时对 `outputStream != null` 注册 `StreamTarget` 且仅创建 0 字节 `new DataBuffer()`
- 按 ISO 15740 兼容 `mDataLength == 0xFFFFFFFFFFFFFFFF (-1L)` 未知长度流式接收，遇到已知 `long` 长度时仍严格校验 `dataRemaining`
- 接收 `Data` / `EndData` 时只累加 `mStreamedByteCount`，并支持 `interrupt()` / `close()` 即时中断等待

### 改造点 4：超过 4 GB 体积查询（`SonyCameraClient`）
- 标准 PTP `GetObjectInfo` 的 `mObjectCompressedSize` 为 32 位，>4 GB 文件时相机会返回 `0xFFFFFFFF`
- 若相机支持 MTP `0x9803 (GetObjectPropValue)`，自动降级查询 64 位属性 `0xDC04 (ObjectSize)` 获取真实文件大小

### 改造点 5：高层 API 与安全衔接
- `PtpTransport.Session` 扩展 `executeTransaction(Request, DataLoadListener, OutputStream)`
- `PtpSession.getObjectToStream()` 与 `SonyCameraClient.downloadPhotoToStream()` 对接 `MediaSaver` 流式落盘

> 经过这次改造，下载任意大视频的常驻内存稳定在 ~64 KB，2 GB+ / >4 GB 多包视频均可稳定落盘。

---

## 5. 已踩的坑 & 注意事项

### 5.1 网络绑定
国产 ROM 会阻止 Socket 级别的 `bindToNetwork()`，报 `EPERM`。
**解决**：使用进程级绑定 `connectivityManager.bindProcessToNetwork(network)`。

### 5.2 ZV-E10 的 GetPartialObject 不可用
标准 PTP 有 `GetPartialObject (0x101b)` 用于分块下载。
ZV-E10 v2.02 实测：对 JPG / ARW 等对象句柄请求 `GetPartialObject`，即使 `offset=0` 也会直接返回 `0x2009 InvalidObjectHandle`。
**结论**：索尼该固件未对“发送到智能手机”开放可用 `GetPartialObject`，项目中已彻底移除废弃的 `GetPartialObject` 探测代码。
**解决**：下载全部走真正的 64 KB Socket 流式 `GetObject`（注意：断线后无法断点续传，只能从 0 重传）。

### 5.3 缩略图与竖拍朝向
- 索尼标准 `GetThumb (0x100A)` 返回剥离了 EXIF 的 `160x120` 横向原片缩略图；当设备支持 MTP `0x9803 (GetObjectPropValue)` 时，优先查询索尼扩展属性 `0xD8B1 (SONY_THUMBNAIL_DATA)`，解包 `AUINT8` 即可直接拿到已旋转为正确竖拍方向的缩略图，失败或不支持时再回退 `GetThumb (0x100A)`。
- 视频文件通常没有缩略图，`getThumb()` 会返回异常或空数据，需加 try-catch 并显示占位图标。

### 5.4 格式码
相机返回的格式码不完全遵循标准：
- JPEG 可能是 `0x3801`
- RAW (ARW) 是 `0xB101`
- 视频格式码不固定，需要按文件名扩展名兜底判断

**策略**：只跳过 `0x3001`（文件夹），其余全部保留；再用格式码 + 扩展名分类。

### 5.5 MediaStore 清理
Android 10+ 写入 MediaStore 时设置 `IS_PENDING=1`，失败后必须删除或标记为失败，否则会留下只有几百字节的损坏文件。

### 5.6 系统已保存 Wi-Fi 与 `WifiNetworkSpecifier` 冲突
实机踩坑验证：若用户此前曾在手机**系统 Wi-Fi 设置**中手动连接并“保存/记住”过相机的 `DIRECT-...` 热点，Android 系统内置的自动重连/屏蔽评分状态会干扰 App 内 `WifiNetworkSpecifier` 自动静默直连。请在系统 Wi-Fi 中“忘记该网络”，只通过 App 内扫码保存并用 `WifiNetworkSpecifier` 连接即可每次稳定自动直连。

---

## 6. 构建与发布

### 6.1 本地构建
```bash
./gradlew assembleDebug
```
APK 输出在 `app/build/outputs/apk/debug/app-debug.apk`。

### 6.2 GitHub Actions
工作流文件：`.github/workflows/android.yml`
- 每次 push 到 main 自动触发
- 编译 debug APK
- 产物可在 Actions → 最新 run → Artifacts 中下载

### 6.3 发布到 GitHub Releases
```bash
# 先获取最新 Actions 产物中的 APK
# 然后创建 release
gh release create v0.1.0 app-debug.apk --title "SonyPhotoTransfer v0.1.0" --notes "..."
```

---

## 7. 未来维护 & 更新建议

### 7.1 如果要支持更多索尼机型
- 不同机型可能有不同的 PTP 端口或配对要求
- 建议先扫常见端口：10000、15740、64321
- 测试 `getThumb()` 和 `getObjectToStream()` 行为是否一致

### 7.2 如果要支持缩略图缓存到磁盘
目前缩略图缓存在内存 ConcurrentHashMap 中，照片多的时候仍会占内存。
可改为：
- 缩略图保存到 `context.cacheDir` / `thumbnails/`
- 用 `handle` 做文件名（如 `thumb_<handle>.jpg`）

### 7.3 如果要支持后台下载
目前下载绑定在 ViewModelScope，切后台可能被系统杀。
可改为：
- WorkManager + Foreground Service
- 下载进度通过 Notification 展示

### 7.4 如果要支持实时取景 / 遥控拍照
ZV-E10 的 PTP/IP 应该支持 `InitiateCapture`。
可扩展：
- 添加拍照按钮
- 调用 `PtpSession.initiateCapture()`

### 7.5 如果要支持更多视频格式
目前识别：`.mp4 .mov .mts .m2ts .avi`
若相机生成 `.mpg` / `.avchd` / `.xavc` 等，需要扩展 `classifyFormat()` 中的扩展名列表。

### 7.6 内存与性能
- `largeHeap="true"` 已加，但流式下载后其实不再需要，可保留作为保险
- 缩略图加载可限制并发数量（如用 Semaphore），避免同时解码大量缩略图

### 7.7 稳定性
- PTP/IP 连接在相机休眠或切换模式时会断开，需要优雅的重新连接逻辑
- 当前 `disconnect()` 只是关闭 socket，下次进入会重建 session

### 7.8 安全性
- 不要硬编码 API key 或凭证到代码中
- 当前项目无后端，不需要网络权限之外的敏感权限

---

## 8. 设计哲学

- **极简**：只做传图，不做编辑、不做社交
- **稳定优先**：宁可慢一点，也不能闪退
- **开源可维护**：libptp 源码直接集成，方便针对索尼设备魔改
- **日志驱动**：关键节点都有 Log，出问题先看 logcat

---

## 9. 常用调试命令

```bash
# 只看本 App 日志
logcat -v time | grep -E "SonyCam|CameraVM"

# 抓崩溃
logcat -v time | grep -E "FATAL|AndroidRuntime|SonyCam|CameraVM|Exception"

# 确认相机端口开放
nc -vz 192.168.122.1 15740
```

---

## 10. 参考资源

- libptp 原始仓库：https://github.com/Fimagena/libptp
- PTP/IP 协议：ISO 15740
- 索尼 Imaging Edge Mobile（官方 App，本项目灵感受挫之源）

---

**维护者备注**：
每次修改 libptp 内部类后，务必在真机上测试大文件（>500MB）下载，模拟器和小文件无法暴露 OOM 问题。
