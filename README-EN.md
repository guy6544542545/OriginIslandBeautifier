# ZeroXWare::OriginRE

[Русский](README.md) · **English** · [中文](README-CN.md)

**OriginRE** is a module for the vivo X300 running the Chinese version of OriginOS 7. It’s part of the **ZeroXWare** software family.

OriginRE brings iOS 26 style glass, a notification center that slides down as a sheet, the genie animation, new icons and new island cards. It also adds what the Chinese firmware lacks: Google services, Circle to Search, Android's own volume panel and power menu.

Builds are posted on the forum: [forum.zeroxware.cc/threads/20](https://forum.zeroxware.cc/threads/20).

<p align="center">
  <img src="docs/media/screenshots/glass-icons.webp" width="31%" alt="Glass icons and dock on the home screen">
  <img src="docs/media/screenshots/aniclock.webp" width="31%" alt="Anime clock and player on the lock screen">
  <img src="docs/media/screenshots/control-center.webp" width="31%" alt="Control center with glass tiles">
</p>

<p align="center">
  <a href="docs/media/videos/zeroxware.mp4"><strong>▶ Watch OriginRE in action</strong></a> · 31 s · MP4 · 9.3 MB
</p>

<details>
<summary>6 more screenshots</summary>

<p align="center">
  <img src="docs/media/screenshots/glass-widgets.webp" width="31%" alt="Glass clock, calendar and battery widgets">
  <img src="docs/media/screenshots/icon-physics.webp" width="31%" alt="Icons and folders after shaking the phone">
  <img src="docs/media/screenshots/notification-center.webp" width="31%" alt="Notification center with clock and player">
</p>

<p align="center">
  <img src="docs/media/screenshots/zeroxware-en.webp" width="31%" alt="Main settings screen for OriginRE">
  <img src="docs/media/screenshots/glass-settings-en.webp" width="31%" alt="Glass settings in OriginRE">
  <img src="docs/media/screenshots/island-flashlight.webp" width="31%" alt="Flashlight brightness in Origin Island">
</p>

</details>

## Features

### Glass

- Two kinds to pick from: vivo's glass, or our own take on iOS 26 with a lens at the edge, a rainbow fringe and highlights that turn as you tilt the phone.
- Clear, light and dark themes. Tint, tone, blur, frost and refraction all have sliders.
- Glass on the home screen, in the shade and control center, on icons, widgets and notifications.

### Home screen

- Glass icons with glyphs: themed, Flux style, or iOS style where the whole icon turns into shades of white.
- Two-tone Flux icons from OxygenOS 16 with your choice of colour, shape, size and corner radius.
- Material You icons, round AOSP icons and third-party icon packs, with missing icons recoloured to match.
- Shortcuts without the app badge in the corner and up to 2×2 in size, folders without a plate.
- Glass battery, date and clock widgets. Google Discover in place of vivo's left screen.
- Icons, the dock and the search pill shift as you tilt the phone.
- Icons jiggle while you edit the home screen, like on iOS. Shake the phone and they fall down.

[▶ Falling icons](docs/media/videos/icon-physics.mp4)

### Opening apps

- Genie: the window pours out of its icon like a funnel and flows back in. The funnel shape and how it reacts to swipe speed are adjustable.
- Faster or slower open and close animations.

[▶ Genie animation and glass settings](docs/media/videos/genie-and-glass.mp4)

### Lock screen

- Anime clock: pixel-art girls hold the digits of the time.
- The clock, widgets and notifications shift as you tilt the phone.
- A lock and a face scan ring around the camera, like on the iPhone.
- Notifications stay after you unlock, and a long list scrolls up over the clock.

[▶ Anime clock and unlock animation](docs/media/videos/aniclock-and-unlock.mp4)

### Shade

- iOS notification center: the lock screen slides down as a glass sheet, and swiping it up plays the unlock animation.
- App and system icons in notifications sit on glass, avatars and pictures turn monochrome and see-through.
- Control center tiles shift with tilt and fall when you shake the phone.
- Shade blur strength, and the screen behind it can stay in place instead of zooming out.

[▶ Notification center](docs/media/videos/notification-center.mp4) · [▶ Falling tiles](docs/media/videos/control-center-physics.mp4)

### Origin Island

- Android 16 Live Updates, downloads and timers as cards.
- Name and battery of Bluetooth headphones when they connect.
- Yandex Maps navigation: next turn, lanes and traffic lights.
- Flashlight brightness, an island when you copy text or when an app notices a screenshot, island height.

[▶ Music player in Origin Island](docs/media/videos/origin-island.mp4)

### Player

- Synced lyrics in the Origin full screen player for Spotify, Tidal and AIMP, taken from LRCLIB.
- Spotify playback mode button and likes in the island and the control center player.

### Google

- Quick Share, Fast Pair, Find Hub and the other services Google turns off on Chinese firmware.
- Circle to Search on a long press of the gesture bar, with scroll and translate.
- Pushes wake closed apps, the way they do on global firmware.

### Buttons and system

- Gemini on a power button hold, power menu on power + volume up, like on a Pixel.
- Soft restart slider in the power menu.
- The screen edge dents next to a pressed side key.
- Predictive back gesture, Android's own volume panel and power menu.
- The globe key under the keyboard switches languages and can move to the right.
- AOSP package installer without vivo's checks.
- Your own picture or GIF and your own specs on the About phone screen.

Every feature with all its settings is listed in [docs/MODULES.md](docs/MODULES.md) (in Russian).

## Requirements

- vivo X300 on Chinese OriginOS 7 (Android 17). Other models and firmware have not been tested.
- Root.
- Vector (LSPosed).

## Installation

1. Install the APK from the forum, or build it from source ([build notes](docs/DEVELOPMENT.md), in Russian).
2. Enable the module in Vector and tick the apps Vector marks as recommended for it.
3. Do a soft restart: `su -c setprop ctl.restart zygote`. A normal reboot works too, as long as it does not cost you root.
4. Open the ZeroXWare app and enable the OriginRE features you want. If a setting needs the home screen or SystemUI restarted, the app offers to do it.

After updating the module, soft restart again: Vector loads the module into a process only when that process starts.

## License

OriginRE is licensed under GPLv3 with additional terms. Forks must use their own names, identify themselves as modified versions and keep the attribution specified in [NOTICE.md](NOTICE.md). See [LICENSE](LICENSE) for the full GPLv3 text. The Flux icon artwork comes from OxygenOS 16 and belongs to OnePlus; it is not under the GPL.

## Support the author

If you like the module and want to say thanks, the wallets are below. Send only on the network shown next to each address, or the transfer may be lost.

**GRAM (ex-TON)**, TON network:

```
UQDj13psKrELIELzhgY89_-WTpLVmsQnRGUbQVqMNwkIq0XJ
```

**USDT**, BNB Smart Chain (BEP-20):

```
0x5feEa3504a81899E908d55e5C13661f91382C278
```

**Tron**, TRON network:

```
TRiQ9vhum5Md7E4HAtUUojqP43xBBGfWST
```

**Bitcoin**, Bitcoin network:

```
bc1q7f7ad3r9hxa6qtwps734zmngtc72ta37f77sx8
```
