# SkyTools

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Min SDK](https://img.shields.io/badge/minSdk-26-green.svg)]()
[![Version](https://img.shields.io/badge/version-1.31.20-orange.svg)]()
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-blue.svg)]()

SkyTools 是一款《光·遇》（Sky: Children of the Light）玩家的 Android 伴侣工具箱：
每日任务、活动日历、备忘录、任务清单、身高测算、二维码识别，以及一套可高度定制的悬浮窗体系（主悬浮球 + 独立快捷浮球）。

> 本项目与 thatgamecompany / 网易无关，为第三方非官方工具。所有数据均保存在本机。

## 功能

- **每日任务一键查看**：通过 [Shizuku](https://shizuku.rikka.app/) 以 UHID 虚拟键盘发送左 Shift 键值，无需点击坐标、无需注入游戏进程；参考 Skytasker 的实现方案
- **悬浮窗体系**
  - 主悬浮球：可拖动、6 档大小、样式 / 图标可定制，支持液态玻璃面板与毛玻璃背景；
    **长按弹出半圆快捷轮盘**（最多 4 个动作，可自定义：扫码识别 / 断网 / 任务卡 / 音乐控制 / 隐藏界面等）；
    隐藏界面后从通知栏一点即恢复
  - 独立快捷浮球：与主球互不影响，可单独运行；支持 11 种内置图标 + 相册自定义图标、独立大小与配色、拖动保存位置
  - 快捷操作：每日任务、今日任务 / 日历迷你卡、返回 / 主页 / 最近任务 / 通知栏，以及打开指定面板页
  - 主界面 / 悬浮窗全部使用 iOS 风格底部 Action Sheet 与弹性动效
- **活动日历**：活动日、复刻、特殊事件（碎石 / 红石雨等），遇境 / 云巢天气与
  下次变化倒计时、碎石降落实时倒计时，日期详情
- **身高测算**：屏幕识别二维码或手动粘贴二维码内容，自动解析身高号数与角色 ID；结果支持一键复制或生成分享截图；测量历史自动记录（最近 50 条，可清空）
- **二维码识别**：识别时自动隐藏全部悬浮窗，识别完成后恢复
- **备忘录与任务**：本地轻量记录，自动保存
- **音乐播放（v1.26.0 起）**：融合网易云 / QQ 音乐 / 酷狗三音源
  - 一个搜索框同时搜三个平台，结果按音源分节；发现页聚合三源推荐与榜单
  - 登录：扫码 / 手机号+密码（网易云）/ 粘贴 Cookie / 内置浏览器官网登录
  - 播放：封面进度条、随机循环、音质切换、下一首预取、多源自动兜底
  - 队列：下一首播放 / 加入队列 / 删除清空 / 歌单整单加入；退后台或被系统清理后
    自动恢复队列与播到哪首（恢复为暂停，点播放继续）
  - 歌词浮窗：整页滚动歌词（当前行高亮居中），透明 / 可拖动 / 右下角缩放 /
    锁定穿透，最小仍保三句，A-/A+ 字号、文字色、高亮扫光与速度可调
  - 长按歌曲可加入歌单、查看歌手、查看专辑
  - VIP 歌曲统一标记；悬浮窗音乐页五视图（播放/歌词/发现/搜索/队列）
- **断网丢包快捷开关**：本地 VPN 黑洞让全部流量丢包（不等同关数据开关），
  主界面 / 悬浮窗 / 快捷浮球都能一键开或关，状态三处互通，SkyTools 自身不受影响
- **数据备份 / 恢复（v1.31.16 起）**：设置 → 关于 → 备份数据，全部本地数据
  （备忘、任务、快捷按钮、设置、音乐登录、播放队列）一键导出 JSON；换机 / 重装可从文件恢复
- **防熄屏 / 浮球位置锁定**：需要时保持屏幕常亮；锁定后浮球不可拖动（防误碰）
- **悬浮窗位置记忆**：横竖屏各记一套，按真实屏幕百分比存取 + 心跳自愈——
  旋转 / 重启 / 被杀后精确还原
- **应用内更新（v1.31.0 起）**：设置 → 关于 → 检测新版；应用内下载安装
  （直连失败自动切镜像源、断点续传、下载后校验官方签名），或跳过指定版本
- **外观**：浅色 / 深色 / 跟随系统，10 种强调色，自定义背景图与不透明度，
  歌词文字色与高亮色自定义、扫光动态开关与速度

## 系统要求

- Android 8.0（API 26）及以上
- 每日任务与快捷浮球的全局按键需要 [Shizuku](https://shizuku.rikka.app/)（或 Sui / 无线 ADB）
- 每日任务发送键值需要 **arm64-v8a** 设备（与 `libvkbd.so` 一致）
- 悬浮窗、无障碍服务、屏幕捕获权限按需授予

## 安装

1. 前往 [Releases](../../releases/latest) 下载最新 APK 并安装
2. 首次打开按引导授予悬浮窗 / 通知权限
3. 使用每日任务前：安装并启动 Shizuku，在设置页完成授权
4. 已装旧版：设置 → 关于 → 检测新版，直接应用内更新

## 构建

```bash
# Android Studio 直接打开本目录即可；命令行：
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

- Gradle 8.7 / AGP 8.6.1 / JDK 17；Release 构建启用 R8 混淆
- 第三方依赖以本地 jar 形式放在 `app/libs/`（Shizuku 13.1.5、ZXing 3.5.2）

## 源码结构

```
app/src/main/java/com/shier/skytools/
├── core/     纯逻辑
│   ├── Prefs.java          设置、快捷操作、备忘、任务持久化
│   ├── SkyData.java        日历 / 活动 / 地图 / 时间数据
│   ├── DailyTrigger.java   「查看每日任务」触发链（拉起光遇 → 发送键值）
│   ├── QrUtil.java         二维码解码
│   ├── HeightDecoder.java  身高二维码解析
│   ├── HeightShare.java    身高结果分享卡片
│   ├── UpdateKit.java      应用内更新（检查 / 下载 / 备用源 / 断点续传）
│   ├── ApkProvider.java    系统安装器对接
│   ├── NetBlackhole.java + BlackholeVpnService.java   断网丢包
│   └── KeepAwake.java      防熄屏
├── ui/       界面与系统组件
│   ├── MainActivity.java   主界面
│   ├── OverlayService.java 悬浮球 / 面板 / 快捷浮球 / 迷你卡
│   ├── Ui.java, Icon.java  设计系统与图标
│   ├── Sheet.java          iOS 风格底部操作表 / 弹窗
│   ├── SkyAccessibilityService.java   全局按键服务
│   ├── ScreenCaptureService.java      屏幕捕获服务
│   └── ImagePickerActivity.java, CaptureActivity.java
└── shizuku/  Shizuku 特权通道
    ├── VkbdSession.java            libvkbd.so 常驻会话
    └── SkyShizukuKeySender.java    UHID 左 Shift 键值发送器
```

```
app/src/main/kotlin/com/shier/skytools/music/
├── Bus.kt / QueueStore.kt      播放状态总线 / 队列持久化
├── player/PlayerService.kt     播放服务（预取 / 换源兜底 / MediaSession）
├── music/                      网易云 / QQ / 酷狗三音源实现
├── net/                        HTTP / JSON / Weapi 加密 / QQ 授权通道
└── lyrics/Lyrics.kt            逐字歌词解析（yrc / KRC / LRC）
```

## 致谢

- **Skytasker**（MIT，Copyright (c) 2026 KS ACH）— `libvkbd.so` 与 UHID 虚拟键盘方案参考
- **ZXing**（Apache-2.0）— 二维码解码
- **Shizuku**（Apache-2.0）— 特权 API 框架

详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 许可证

[MIT](LICENSE)
