# OriginOS 7 / Android 17 `libminikin.so` Heap Corruption Reproducer

Minimal reproducer and crash evidence for a native memory corruption bug in vivo OriginOS 7's `minikin::MeasuredData::boringLayoutUseMeasuredDataDoFLayout` (`/system/lib64/libminikin.so`).

## Affected Environment

- **Device**: vivo X300 Pro (`V2502A` / `PD2502`, Hardware `k6993v1_64`)
- **OS**: OriginOS 7 / Android 17
- **Softversion**: `PD2502B_A_17.1.13.26.W10.V000L1`
- **Build fingerprint**: `vivo/PD2502/PD2502:17/CP2A.260605.016_V000L1/261209140248:user/release-keys`
- **Kernel**: `6.12.81-android16-6-g653286294e02-abogki584972954-4k`
- **System Library BuildIds**:
  - `/system/lib64/libminikin.so`: `8662fdd546e68756934f67e0808be3f7`
  - `/system/lib64/libhwui.so`: `a4956b4387242f754d16f11dff898cd3`
  - `/system/framework/arm64/boot-framework.oat`: `9a9967678e8d75dddcaa0aa051ddcce6129cf9b5`

## Summary

In React Native (Fabric / New Architecture, RN 0.86.3) apps such as `sh.paseo`, standard public Android text measurement (`android.text.BoringLayout.isBoring()`) is invoked frequently from background layout/JS threads (`mqt_v_js`) while streaming text updates.

On OriginOS 7, `BoringLayout.isBoring()` internally enters vivo's `Paint.boringLayoutUseMeasuredDataDoFLayout()` → `MeasuredData.boringLayoutUseMeasuredDataDoFLayout()` → `minikin::MeasuredData::boringLayoutUseMeasuredDataDoFLayout()`.

Disassembly of `libminikin.so` (`0x1de720`–`0x1de8ec`) shows that `boringLayoutUseMeasuredDataDoFLayout` clears (`end = begin`) and resizes (`std::vector<float>::__append(text.size(), 0.0f)`) five `std::vector<float>` members (`+0x00`, `+0x18`, `+0x30`, `+0x48`, `+0x60`) on `MeasuredData` with **no synchronization**.

When concurrent access or reallocation races occur:
1. **Direct overflow write (`SEGV_ACCERR`)**: `end - begin` underflows, causing `__memcpy_aarch64_simd` to attempt a **4.29 GB** copy (`x2 = 0x00000000ffeac580`) and crash immediately. See [`crashes/paseo-2026-12-21-segv-accerr.txt`](crashes/paseo-2026-12-21-segv-accerr.txt).
2. **Delayed heap corruption (`Scudo ERROR: chunk header is zero` / `SIGSEGV 0x8`)**: `std::vector<float>::__append` writes `0.0f` (`0x00000000`) over adjacent Scudo heap chunks, zeroing chunk headers or C++ vtable pointers and causing delayed crashes in unrelated destructors (`folly::dynamic::destroy()`, `ShadowNode::~ShadowNode()`, `EventEmitterWrapper.destroy()`).
3. **UBSan abort in this minimal reproducer**: Reproduces in `< 0.5s` on `PD2502B_A_17.1.13.26.W10.V000L1` with `Abort message: 'ubsan: mul-overflow'` inside `std::vector<float>::__append` called from `minikin::MeasuredData::boringLayoutUseMeasuredDataDoFLayout`. See [`crashes/repro-2026-12-22-ubsan-mul-overflow.txt`](crashes/repro-2026-12-22-ubsan-mul-overflow.txt).

## Note on Standard AOSP

On standard AOSP devices (Pixel, etc.), `android.graphics.text.MeasuredData` and `Paint.boringLayoutUseMeasuredDataDoFLayout` do not exist; this reproducer catches `ClassNotFoundException` and exits cleanly without crashing.

In real apps (`sh.paseo`), no reflection is used—the crash is reached through the standard public API `android.text.BoringLayout.isBoring()` (`#07 android.text.BoringLayout.isBoring+1596` → `#06 Paint.boringLayoutUseMeasuredDataDoFLayout` → `#02 libminikin.so`). This reproducer invokes the internal `MeasuredData` path directly to reliably hit the race window within 1 second for debugging and fix verification.

## Build & Run

Requires `ANDROID_HOME` (with `platforms/android-36` and `build-tools/36.0.0`, or override via `ANDROID_API` / `BUILD_TOOLS`) and JDK 17/21.

```bash
./build.sh
adb install -r build/boring-repro.apk
adb shell am start -n com.repro.boringlayout/.MainActivity
```

Check crash output:

```bash
adb logcat -d -b crash | tail -n 40
```

Prebuilt APK is also included at [`prebuilt/boring-repro.apk`](prebuilt/boring-repro.apk).
