# Rust migration

The first production migration is the isolated cgroup writer used by the native
starter. The existing C++ call site and its cgroup::switch_cgroup interface
remain intact; the implementation now crosses a small C ABI into rust/native.

## Build requirements

- Rust stable with the Android targets installed:
  - aarch64-linux-android
  - armv7-linux-androideabi
  - i686-linux-android
  - x86_64-linux-android
- Android NDK configured by the Android Gradle Plugin.
- Cargo available on PATH.

Install the targets with:

    rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android

CMake invokes Cargo for the ABI currently being built and links the resulting
static library into the existing starter executable.

## Migration boundaries

The Android UI, framework-facing services, Binder APIs, and server remain on
Kotlin/Java. They depend heavily on Android framework classes and generated
AIDL, so replacing them with Rust would add JNI/IPC complexity without a clear
benefit.

The ADB pairing implementation remains on C++ for now because it is tightly
coupled to the project's BoringSSL prefab dependency and an existing JNI
contract. The starter's process orchestration and SELinux integration also
remain unchanged in this first step.

Further native modules should move only when their FFI boundary, Android NDK
build, and behavior can be validated independently on all four ABIs.
