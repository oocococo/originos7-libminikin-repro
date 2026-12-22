# OriginOS 7 / Android 17 `libminikin.so` Heap Corruption Reproducer

Minimal **100% public Android SDK API** reproducer (zero reflection, zero hidden APIs) and crash evidence for a native memory corruption bug in vivo OriginOS 7's `android.graphics.Paint` / `minikin::MeasuredData` (`/system/lib64/libminikin.so`).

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

## Root Cause

Two bugs combine to cause native heap corruption even when apps follow standard Android thread-safety rules (every thread owns its own `TextPaint` instance):

1. **Java layer (`android.graphics.Paint.setClassVariablesFrom(Paint)` in `boot-framework.oat`)**:
   When a `TextPaint` is copied via the standard public copy constructor `new TextPaint(basePaint)` or `paint.set(basePaint)`, vivo's `Paint.setClassVariablesFrom` **shallow-copies** the internal `mCurrentMeasuredData` reference:
   ```java
   this.mCurrentMeasuredData = src.mCurrentMeasuredData;
   ```
   Because `TextView.onMeasure()` attaches `TextView.mMeasuredData` to `TextView.mTextPaint`, any `TextPaint` copied from `tv.getPaint()` (or from another `TextPaint` with `mCurrentMeasuredData` set) silently shares the **same underlying C++ `minikin::MeasuredData` pointer** across all copies and threads.

2. **Native layer (`minikin::MeasuredData` in `/system/lib64/libminikin.so`)**:
   `BoringLayout.isBoring()` enters `minikin::MeasuredData::initMeasuredCharsDatas()` and `minikin::MeasuredData::boringLayoutUseMeasuredDataDoFLayout()` (`0x1de720`–`0x1de8ec`), which perform unlocked `clear()` (`end = begin`) and `std::vector<float>::__append(len, 0.0f)` on `std::vector<float>` members.

When multiple threads concurrently call `BoringLayout.isBoring()` with their own `new TextPaint(basePaint)` copies:
- **Direct overflow write (`SEGV_ACCERR`)**: In real apps such as `sh.paseo` (React Native Fabric 0.86.3), `end - begin` underflows and `__memcpy_aarch64_simd` attempts a **4.29 GB** copy (`x2 = 0x00000000ffeac580`). See [`crashes/paseo-2026-12-21-segv-accerr.txt`](crashes/paseo-2026-12-21-segv-accerr.txt).
- **Delayed heap corruption (`Scudo ERROR: chunk header is zero` / `SIGSEGV 0x8`)**: `std::vector<float>::__append` writes `0.0f` (`0x00000000`) over adjacent Scudo heap chunks, zeroing chunk headers or C++ vtable pointers and crashing later in unrelated destructors (`folly::dynamic::destroy()`, `ShadowNode::~ShadowNode()`, `EventEmitterWrapper.destroy()`).
- **Deterministic UBSan abort in this reproducer**: Reproduces in **~2 seconds** on `PD2502B_A_17.1.13.26.W10.V000L1` with `Abort message: 'ubsan: mul-overflow'` inside `std::vector<float>::__append` ← `minikin::MeasuredData::initMeasuredCharsDatas` ← `android.text.BoringLayout.isBoring`. See [`crashes/repro-2026-12-22-ubsan-mul-overflow.txt`](crashes/repro-2026-12-22-ubsan-mul-overflow.txt).

## Suggested Fix

1. Do **not** shallow-copy `mCurrentMeasuredData` in `Paint.setClassVariablesFrom(Paint)` (set `this.mCurrentMeasuredData = null` or allocate an independent `MeasuredData` instance on copy).
2. Guard `minikin::MeasuredData` vector mutations (`initMeasuredCharsDatas`, `boringLayoutUseMeasuredDataDoFLayout`, etc.) with synchronization or thread-local storage so concurrent calls cannot corrupt heap memory even if a `Paint` instance is shared.

## Behavior on Standard AOSP

This reproducer uses **only standard public Android SDK APIs** (`TextView`, `TextView.measure()`, `new TextPaint(Paint)`, `BoringLayout.isBoring()`). Every worker thread operates on its own distinct `TextPaint` instance. On standard AOSP devices (Pixel, Android Emulator, etc.), all 50 rounds complete cleanly with zero crashes.

## Build & Run

Requires `ANDROID_HOME` (with `platforms/android-36` and `build-tools/36.0.0`, or override via `ANDROID_API` / `BUILD_TOOLS`) and JDK 17/21.

```bash
./build.sh
adb install -r build/boring-repro.apk
adb shell am start -n com.repro.boringlayout/.MainActivity
```

Check crash output:

```bash
adb logcat -d -b crash | tail -n 50
```

Prebuilt APK is also included at [`prebuilt/boring-repro.apk`](prebuilt/boring-repro.apk).
