# SkyTools

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Min SDK](https://img.shields.io/badge/minSdk-26-green.svg)]()
[![Version](https://img.shields.io/badge/version-1.26.11-orange.svg)]()
[![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-blue.svg)]()

SkyTools 是一款《光·遇》（Sky: Children of the Light）玩家的 Android 伴侣工具箱：
每日任务、活动日历、备忘录、任务清单、光翼查询、身高测算、二维码识别，以及一套可高度定制的悬浮窗体系（主悬浮球 + 独立快捷浮球）。

> 本项目与 thatgamecompany / 网易无关，为第三方非官方工具。所有数据均保存在本机。

## 功能

- **每日任务一键查看**：通过 [Shizuku](https://shizuku.rikka.app/) 以 UHID 虚拟键盘发送左 Shift 键值，无需点击坐标、无需注入游戏进程；参考 Skytasker 的实现方案
- **悬浮窗体系**
  - 主悬浮球：可拖动、6 档大小、样式 / 图标可定制，支持液态玻璃面板与毛玻璃背景
  - 独立快捷浮球：与主球互不影响，可单独运行；支持 11 种内置图标 + 相册自定义图标、独立大小与配色、拖动保存位置
  - 快捷操作：每日任务、今日任务 / 日历迷你卡、返回 / 主页 / 最近任务 / 通知栏，以及打开指定面板页
  - 主界面 / 悬浮窗全部使用 iOS 风格底部 Action Sheet 与弹性动效
- **活动日历**：活动日、复刻、特殊事件（碎石 / 红石雨等），日期详情与倒计时
- **光翼查询**：输入角色短 ID，按 Cloudflare 主线 → 国内备用 → 旧接口自动切换查询并缓存结果
- **身高测算**：屏幕识别二维码或手动粘贴二维码内容，自动解析身高号数与角色 ID；结果支持一键复制或生成分享截图
- **二维码识别**：识别时自动隐藏全部悬浮窗，识别完成后恢复
- **备忘录与任务**：本地轻量记录，自动保存
- **音乐播放（v1.26.0 起）**：融合网易云 / QQ 音乐 / 酷狗三音源
  - 一个搜索框同时搜三个平台，结果按音源分节；发现页聚合三源推荐与榜单
  - 登录：扫码 / 手机号+密码（网易云）/ 粘贴 Cookie / 内置浏览器官网登录
  - 播放：封面进度条、随机循环、音质切换、下一首预取、多源自动兜底
  - 队列：下一首播放 / 加入队列 / 删除清空 / 歌单整单加入
  - 歌词：逐字扫光歌词条 + 滚动歌词浮窗（透明、可拖动、右下角缩放、缩到最小仍显示两句，
    带上一首/播放暂停/下一首控制，字号/颜色/扫光速度可调）
  - 长按歌曲可加入歌单、查看歌手、查看专辑
  - VIP 歌曲统一标记；悬浮窗音乐页五视图（播放/歌词/发现/搜索/队列）
- **断网丢包快捷开关**：本地 VPN 黑洞让全部流量丢包（不等同关数据开关），
  主界面 / 悬浮窗 / 快捷浮球都能一键开或关，SkyTools 自身不受影响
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

## 构建

```bash
# Android Studio 直接打开本目录即可；命令行：
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

- Gradle 8.7 / AGP 8.6.1 / JDK 17
- 第三方依赖以本地 jar 形式放在 `app/libs/`（Shizuku 13.1.5、ZXing 3.5.2）

## 源码结构

```
app/src/main/java/com/sky/companion/
├── core/     纯逻辑
│   ├── Prefs.java          设置、快捷操作、备忘、任务持久化
│   ├── SkyData.java        日历 / 活动 / 地图 / 时间数据
│   ├── DailyTrigger.java   「查看每日任务」触发链（拉起光遇 → 发送键值）
│   ├── WingsClient.java    光翼查询客户端（多线路）
│   ├── QrUtil.java         二维码解码
│   └── HeightDecoder.java  身高二维码解析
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

## 致谢

- **Skytasker**（MIT，Copyright (c) 2026 KS ACH）— `libvkbd.so` 与 UHID 虚拟键盘方案参考
- **ZXing**（Apache-2.0）— 二维码解码
- **Shizuku**（Apache-2.0）— 特权 API 框架

详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 许可证

[MIT](LICENSE)
