Built-in V2Ray / Xray Core
==========================

MWCvpn already includes the full V2Ray/Xray protocol parser (VMess, VLESS,
Trojan, Shadowsocks), Reality/TLS/WebSocket/gRPC JSON generator, QR code
import/export, subscription fetcher, live speed meter, logs page, and
background VpnService bridge.

GitHub Actions downloads the pinned official AndroidLibXrayLite release and bundles
`libv2ray.aar` into every APK. For local builds, download the same AAR from:
https://github.com/2dust/AndroidLibXrayLite/releases/tag/v26.12.22
and place it at `app/libs/libv2ray.aar`.

`app/build.gradle.kts` automatically bundles AAR/JAR files in `app/libs/`.
Third-party license texts are packaged under `app/src/main/assets/licenses/`.
