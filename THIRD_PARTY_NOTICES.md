# Third-party notices

SkyTools bundles or depends on the following third-party components.

## Skytasker

- Usage: `app/src/main/jniLibs/arm64-v8a/libvkbd.so` (prebuilt arm64 executable) and the UHID
  virtual-keyboard approach used by `shizuku/VkbdSession` and `shizuku/SkyShizukuKeySender`.
- License: MIT — Copyright (c) 2026 KS ACH
- Source: Skytasker project (the original MIT-licensed project).
- Note: SkyTools reuses the prebuilt `libvkbd.so` binary from Skytasker to mount a persistent
  virtual keyboard through Shizuku.

## ZXing

- Usage: `app/libs/zxing-core-3.5.2.jar` for QR code decoding.
- License: Apache License 2.0
- Source: https://github.com/zxing/zxing

## Shizuku

- Usage: `app/libs/shizuku-{api,aidl,shared,provider}-13.1.5.jar` and `rikka.shizuku.ShizukuProvider`
  for privileged shell access on user-authorised devices.
- License: Apache License 2.0 (Shizuku API / provider)
- Source: https://github.com/RikkaApps/Shizuku

All other source code in this repository is licensed under the MIT License — see [LICENSE](LICENSE).
