# ZeroXWare::OriginRE

[Русский](README.md) · [English](README-EN.md) · **中文**

**OriginRE** 是 **ZeroXWare** 系列软件中的一款模块，适用于运行国行版 OriginOS 7 的 vivo X300。

该模块带来 iOS 26 风格的玻璃效果、以玻璃面板下拉的通知中心、神奇效果（Genie）动画、新的图标样式和原子岛卡片，同时补上国行固件缺少的功能：谷歌服务、Circle to Search、原生 Android 音量面板和电源菜单。

安装包发布在论坛：[forum.zeroxware.cc/threads/20](https://forum.zeroxware.cc/threads/20)。

<p align="center">
  <img src="docs/media/screenshots/glass-icons.webp" width="31%" alt="桌面上的玻璃图标和 Dock 栏">
  <img src="docs/media/screenshots/aniclock.webp" width="31%" alt="锁屏上的动漫时钟和播放器">
  <img src="docs/media/screenshots/control-center.webp" width="31%" alt="带有玻璃磁贴的控制中心">
</p>

<p align="center">
  <a href="docs/media/videos/zeroxware.mp4"><strong>▶ 观看 OriginRE 演示</strong></a> · 31 秒 · MP4 · 9.3 MB
</p>

<details>
<summary>查看更多截图（6 张）</summary>

<p align="center">
  <img src="docs/media/screenshots/glass-widgets.webp" width="31%" alt="玻璃风格的时钟、日历和电量小组件">
  <img src="docs/media/screenshots/icon-physics.webp" width="31%" alt="摇晃手机后掉落的图标和文件夹">
  <img src="docs/media/screenshots/notification-center.webp" width="31%" alt="带有时钟和播放器的通知中心">
</p>

<p align="center">
  <img src="docs/media/screenshots/zeroxware-en.webp" width="31%" alt="OriginRE 设置主界面">
  <img src="docs/media/screenshots/glass-settings-en.webp" width="31%" alt="OriginRE 玻璃效果设置">
  <img src="docs/media/screenshots/island-flashlight.webp" width="31%" alt="在原子岛调节手电筒亮度">
</p>

</details>

## 功能

### 玻璃

- 两种玻璃可选：vivo 自带的玻璃，或者我们自己实现的 iOS 26 风格玻璃，边缘有透镜折射、彩虹色边和随手机倾斜转动的高光。
- 透明、浅色、深色三种主题，色调、明暗、模糊、磨砂、折射都可以用滑块调节。
- 玻璃效果覆盖桌面、通知栏、控制中心、图标、小组件和通知。

### 桌面

- 玻璃图标，图形可选主题图标、Flux 风格或 iOS 风格（整个图标变成不同深浅的白色）。
- 来自 OxygenOS 16 的 Flux 双色图标，颜色、形状、大小和圆角可选。
- Material You 主题图标、圆形 AOSP 图标和第三方图标包，图标包里缺少的图标会自动配色。
- 快捷方式可以去掉角落的应用小图标，尺寸最大 2×2；文件夹可以去掉底板。
- 玻璃电量、日期和时钟小组件。负一屏可换成 Google Discover。
- 倾斜手机时，图标、Dock 栏和搜索按钮会跟着移动。
- 编辑桌面时图标会像 iOS 一样抖动，摇一摇手机图标会掉下来。

[▶ 图标掉落效果](docs/media/videos/icon-physics.mp4)

### 打开应用

- 神奇效果：窗口像漏斗一样从图标里流出，关闭时再流回去。漏斗形状和对滑动力度的反应都可以调。
- 调快或调慢打开和关闭应用的动画。

[▶ 神奇效果动画和玻璃设置](docs/media/videos/genie-and-glass.mp4)

### 锁屏

- 动漫时钟：像素风女孩举着时间数字。
- 倾斜手机时，时钟、小组件和通知会跟着移动。
- 摄像头周围显示锁和面部识别光圈，和 iPhone 一样。
- 解锁后通知不会消失，通知较多时列表会盖过时钟向上滚动。

[▶ 动漫时钟和解锁动画](docs/media/videos/aniclock-and-unlock.mp4)

### 通知栏

- iOS 风格通知中心：锁屏界面像玻璃面板一样下拉，上滑收起时播放解锁动画。
- 通知里的应用图标和系统图标放在玻璃底板上，头像和图片变成单色半透明。
- 控制中心的磁贴会随倾斜移动，摇一摇会掉下来。
- 可调通知栏模糊强度，下拉时后面的画面可以不缩小。

[▶ 通知中心](docs/media/videos/notification-center.mp4) · [▶ 磁贴掉落效果](docs/media/videos/control-center-physics.mp4)

### 原子岛

- Android 16 的实时更新（Live Updates），下载和计时器以卡片显示。
- 蓝牙耳机连接时显示名称和电量。
- Yandex 地图导航：下一个转弯、车道和红绿灯。
- 手电筒亮度、复制文字或应用发现截屏时的提示、原子岛高度。

[▶ 原子岛音乐播放器](docs/media/videos/origin-island.mp4)

### 播放器

- Origin 全屏播放器为 Spotify、Tidal 和 AIMP 显示同步歌词，歌词来自 LRCLIB。
- 在原子岛和控制中心播放器里切换 Spotify 播放模式、点赞歌曲。

### 谷歌

- Quick Share、Fast Pair、Find Hub 以及谷歌在国行固件上关闭的其他服务。
- 长按手势条打开 Circle to Search，支持滚动翻译。
- 谷歌推送可以唤醒已关闭的应用，和海外版固件一样。

### 按键与系统

- 长按电源键打开 Gemini，电源键加音量上键打开电源菜单，和 Pixel 一样。
- 电源菜单里的软重启滑块。
- 按下侧键时屏幕边缘会凹陷。
- 预测性返回手势，原生 Android 音量面板和电源菜单。
- 键盘下方的地球键直接切换语言，也可以移到右侧。
- AOSP 安装器，跳过 vivo 的安装检查。
- 在“关于手机”页面使用自己的图片或 GIF 横幅，自定义参数文字。

所有功能和设置的完整列表见 [docs/MODULES.md](docs/MODULES.md)（俄文）。

## 需要什么

- 国行 OriginOS 7（Android 17）的 vivo X300。其他机型和固件没有测试过。
- Root。
- Vector（LSPosed）。

## 安装

1. 从论坛下载 APK，或者自己从源码编译（[编译说明](docs/DEVELOPMENT.md)，俄文）。
2. 在 Vector 中启用模块，并勾选 Vector 标记为本模块推荐的应用。
3. 软重启：`su -c setprop ctl.restart zygote`。如果普通重启后 root 不会丢失，也可以直接重启。
4. 打开 ZeroXWare 应用，启用所需的 OriginRE 功能。如果某个设置需要重启桌面或 SystemUI，应用会提示你。

更新模块后请再软重启一次：Vector 只在进程启动时把模块加载进去。

## 许可证

OriginRE 采用 GPLv3 许可证并附有附加条款。分支项目必须使用自己的名称，明确标注为修改版，并按 [NOTICE.md](NOTICE.md) 的要求保留署名。GPLv3 全文见 [LICENSE](LICENSE)。Flux 图标素材来自 OxygenOS 16，归 OnePlus 所有，不在 GPL 授权范围内。

## 支持作者

如果你喜欢这个模块并想表示感谢，可以通过下面的钱包支持。请只使用地址旁注明的网络转账，否则可能会丢失。

**GRAM（原 TON）**，TON 网络：

```
UQDj13psKrELIELzhgY89_-WTpLVmsQnRGUbQVqMNwkIq0XJ
```

**USDT**，BNB Smart Chain（BEP-20）：

```
0x5feEa3504a81899E908d55e5C13661f91382C278
```

**Tron**，TRON 网络：

```
TRiQ9vhum5Md7E4HAtUUojqP43xBBGfWST
```

**Bitcoin**，比特币网络：

```
bc1q7f7ad3r9hxa6qtwps734zmngtc72ta37f77sx8
```
