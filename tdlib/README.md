TDLib 1.8.73, commit 61f2c63ee8aa0020f00d1d937b3eefb47a466767, built from https://github.com/tdlib/td
with NDK 23.2.8568313 and OpenSSL 1.1.1w for arm64-v8a, armeabi-v7a and x86_64.

To rebuild, run `build-tdlib.sh <commit>` as root in Ubuntu 24.04 (WSL). Then copy the output from
`~/tdbuild/td/example/android/tdlib` into `src/main`: `libs/*/libtdjni.so` to `jniLibs`, and `java` to `java`.
Always update both together, because the Java classes must match the native library.
