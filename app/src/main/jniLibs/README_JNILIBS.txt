Native Tunnel Binaries
======================
GitHub Actions builds pinned DNSTT and tun2socks sources for each supported ABI and packages
the Android executables under the names expected by MWCvpn:

- app/src/main/jniLibs/arm64-v8a/libtun2socks.so
- app/src/main/jniLibs/arm64-v8a/libdnstt.so
- app/src/main/jniLibs/armeabi-v7a/libtun2socks.so
- app/src/main/jniLibs/armeabi-v7a/libdnstt.so
- app/src/main/jniLibs/x86_64/libtun2socks.so
- app/src/main/jniLibs/x86_64/libdnstt.so

DNSTT is launched by MWCvpn. The tun2socks executable is bundled for compatibility with the documented tunnel fallback; the current V2Ray core path passes the TUN file descriptor directly to libv2ray when supported. DNS Shield is implemented in Kotlin and needs no external DNS binary.
