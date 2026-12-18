# Development & Architecture Guide (`billie_fmradio`)

This document captures **how and why** this solution works so any future developer or AI coding agent can continue development immediately without retracing dead ends.

---

## 1. Key Discovery — Do NOT Chase a Kernel Rebuild or `/dev/radio0`

On the **OnePlus Nord N10 5G** (`billie` / `OnePlusN10`, Snapdragon 690 / SM6350) running **LineageOS 24.0 (Android 17)**:

1. **There is NO `/dev/radio0` (`radio-iris`) V4L2 device.** Don't look for one or try to rebuild the kernel to add `CONFIG_RADIO_IRIS`.
   - The wireless chip is Qualcomm **Cherokee 3.2** (`crbtfw32.tlv`, `crnv32.bin`, `vendor.qcom.bluetooth.soc=cherokee`).
   - On Qualcomm **Helium** platforms, FM tuning/control runs over **Bluetooth/FM HCI** via **`vendor.qti.hardware.fm@1.0::IFmHci/default`**, while FM audio uses **`btfm_slim`** (`BTFM_FM_SLIM_TX` / `00-37: SLIMBUS_8 Hostless`).
2. **The kernel, audio policy, mixer paths, and BT service were already ready:**
   - `OnePlusOSS/android_kernel_oneplus_sm6350` (`oneplus/SM6350_R_11.0`) already sets `CONFIG_BTFM_SLIM_WCN3990=y` and defines `BTFM_FM_SLIM_TX`.
   - `LineageOS/android_device_oneplus_billie` (`lineage-24.0`) already includes `AUDIO_DEVICE_OUT_FM`, `AUDIO_DEVICE_IN_FM_TUNER`, `play-fm`, `play-fm headphones`, `capture-fm`, and `vendor/lib64/vendor.qti.hardware.fm@1.0.so`.
   - `/vendor/bin/hw/android.hardware.bluetooth@1.0-service-qti` **already links** `vendor.qti.hardware.fm@1.0.so` and runs `registerPassthroughServiceImplementation` for `IFmHci/default`.
3. **The two exact blockers we found & solved:**
   - **Blocker A — Missing HAL impl & Helium client libs:** `/vendor/lib64/hw/vendor.qti.hardware.fm@1.0-impl.so` (and `/system_ext/lib64/{fm_helium.so, libfm-hci.so, vendor.qti.hardware.fm@1.0.so}`) were absent. We sourced matching `lineage-24.0` `cherokee` builds from `TheMuppets/proprietary_vendor_xiaomi_sm6150-common` and verified **0 missing `DT_NEEDED` libraries** and a **6/6 exact mangled C++ `DataHandler` symbol match** against `billie`'s `/vendor/lib64/hw/android.hardware.bluetooth@1.0-impl-qti.so`.
   - **Blocker B — VINTF SKU mismatch:** `manifest-qva.xml` declared `vendor.qti.hardware.fm@1.0::IFmHci/default` in `/odm/etc/vintf/manifest.xml`, **not** in `/odm/etc/vintf/manifest_2.xml` (or `_8`/`_10`). On `ro.boot.product.hardware.sku=2`, `hwservicemanager` ignored `manifest.xml` and rejected registration with `Service ... must be in VINTF manifest`. Adding a SKU-agnostic fragment at `/vendor/etc/vintf/manifest/vendor.qti.hardware.fm@1.0.xml` (`u:object_r:vendor_configs_file:s0`) fixed it cleanly under **SELinux Enforcing**.

*(Tip: `service list` does NOT show `hwbinder` HIDL services — always verify with `lshal | grep vendor.qti.hardware.fm@1.0::IFmHci`.)*

---

## 2. Hard-Won Runtime Quirks (Don't Regress These!)

1. **Dual `tfa98xx` speaker amps (`4-0034` and `4-0035`):**
   - `TFA_CHIP_SELECTOR=3` only initializes one amp or stays silent.
   - Both **`TERT_MI2S_RX Format = S24_LE`** AND **`TFA_CHIP_SELECTOR = 0`** are required for both `tfa98xx` amps to log `tfa_dev_start success (0)` on `MultiMedia1` (`0,0`).
   - Do **not** switch to `tinyhostless` on `00-39` with `S24_LE` — `00-39` only supports `S16_LE` and fails `hw_params`, whereas the `libtinyalsa` bridge (`MultiMedia2 (0,1)` → `MultiMedia1 (0,0)`) works cleanly for both speakers and headphones, enables software volume/mute, and supports simultaneous recording.
2. **Android 17 `LD_LIBRARY_PATH`:**
   - `fm_helium.so` depends on `libnativehelper.so`, located in `/apex/com.android.art/lib64/` on Android 17.
   - Always invoke `fm_tuner` with:
     ```sh
     LD_LIBRARY_PATH=/system_ext/lib64:/system/lib64:/apex/com.android.art/lib64
     ```
3. **Never spawn a new `su -c` per action/poll:**
   - Earlier builds spawned `su -c` every 1.5s, triggering ~40 Magisk prompts/toasts per minute.
   - `RootFmController.java` now maintains **one persistent interactive `su` shell** with a unique sentinel marker (`__FM_DONE_<seq>__`). Never revert to per-command `ProcessBuilder("su", "-c", ...)`.
4. **Control FIFO security:**
   - `/data/local/tmp/fm_tuner.cmd` MUST stay **`0600`** (root-only). Never set it to `0666` — untrusted apps could inject commands into the root daemon.
   - Recording paths are validated in `is_safe_rec_path()` (rejects `..`, allows only `/sdcard/Music/` or `/data/local/tmp/`).
5. **Recording never touches the microphone:**
   - PCM is captured straight from `MultiMedia2 Mixer SLIM_8_TX` (internal digital FM bus) **before** volume/mute scaling or output routing.
   - Never add `RECORD_AUDIO` or `INTERNET` permissions to `AndroidManifest.xml`.
6. **RDS decoding format:**
   - Qualcomm Helium delivers PS/RT with a **5-byte header**: `ps[0]` = `numPs` (8-byte blocks at `ps[5..]`), `rt[0]` = byte length (text at `rt[5..]`).
   - Always hold `g_rds_lock` when reading/writing/clearing `g_rds_ps` and `g_rds_rt` (updated from the `FM-HCI` callback thread).
7. **Live bind-mount inode note:**
   - When updating `fm_tuner` inside `/data/adb/modules/billie-fm-enabler/system/bin/fm_tuner`, `mv -f` leaves Magisk bind-mounted to the old unlinked inode (`link count = 0`). Always instruct users to **reboot after module updates** (or install via Magisk app + reboot).
8. **Auto Scan peak selection:**
   - Raw RF scans return adjacent skirts (e.g., `102.2`/`102.3`/`102.4` around one broadcast station) and weak noise.
   - `StationStore.filterCleanPeaks()` filters below `scanMinDbm` (`Strong` `-92`, `Normal` `-99`, `All` `-106`), collapses skirts within `±200 kHz` (tie-breaking by `dBm` → `STEREO` → `±100 kHz` neighbor energy), and sorts ascending by frequency.
   - `fm_tuner scan` emits up to `80` entries (`>= -108 dBm`) so dense metro bands aren't truncated.
9. **UX safety rules:**
   - **Zero destructive delete buttons visible in normal listening mode** (prevents pocket/butt-dial deletion). `✕` and `Clear All` only appear inside `Select` mode and always show confirmation dialogs.
   - Android 15+ enforces edge-to-edge layout (`targetSdkVersion=35`), so `MainActivity.buildUi()` applies `WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()` padding.
   - `DialView` stays decoupled and handles live touch drags without rebuilding surrounding views.
   - `UiKit` uses `android.R.color.system_*` (API 31+) with clean dark fallbacks for API 29–30 (`res/values-v31/styles.xml` vs `res/values/styles.xml`).

---

## 3. Repository & Module Map

```text
app/
  AndroidManifest.xml                       # No INTERNET, no RECORD_AUDIO; minSdk 29, targetSdk 35
  build.sh                                  # Zero-Gradle build (aapt2 + javac --release 11 + d8 + zipalign + apksigner)
  res/drawable/ic_launcher.xml              # Vector launcher icon
  res/values/colors.xml, styles.xml         # API 29–30 theme fallback
  res/values-v31/styles.xml                 # Android 12–17 Monet dynamic window theme
  src/com/billie/fmradio/
    UiKit.java                              # M3 Expressive / Monet tokens, capsules, ripples, signalBars(), stationRow()
    DialView.java                           # Custom horizontal sliding analog FM dial with halo needle & markers
    StationStore.java                       # TreeMap saved stations, scan filter/rec-limit prefs, filterCleanPeaks()
    RootFmController.java                   # Single persistent `su` session, immutable FmState, scan/tune/rec control
    MainActivity.java                       # Orchestrator, predictive back, safe Select mode, recording limit UI
daemon/
  fm_tuner.c                                # Helium FM + libtinyalsa bridge (0600 FIFO, RDS lock, WAV guard, media scan)
magisk-module/
  module.prop, customize.sh, action.sh, uninstall.sh
  system/vendor/etc/vintf/manifest/vendor.qti.hardware.fm@1.0.xml
  webroot/index.html                        # Offline WebUI (KSUWebUI / MMRL / WebUI X)
releases/
  billie-fm-enabler-v2.2.zip                # Ready-to-flash Magisk module (includes the 4 .so blobs + fm_tuner)
  billie-fm-radio-v3.4.apk                  # Ready-to-install signed APK
```

---

## 4. Non-Goals & Hard Hardware Limits

- **No HD Radio (`HD1`/`HD2`/`HD3`):** `WCN399x` / Cherokee is analog-only wideband FM; it has no IBOC/OFDM digital demodulator.
- **No Police / Emergency Radio:** Hardware is limited to commercial broadcast FM (`87.5–108.0 MHz` wideband FM).
- **No modifying `/system` or `/vendor` directly:** Everything stays inside Magisk's overlay so LineageOS OTAs remain clean.
- **Never commit keystores (`*.jks`, `*.keystore`), SDK downloads, or personal recordings.**

---

## 5. Build, Verify & Release Checklist

1. **Daemon (`daemon/fm_tuner.c`):**
   ```sh
   clang -O2 -Wall -Wextra -pthread -o fm_tuner daemon/fm_tuner.c -ldl
   ```
2. **APK (`app/build.sh`):**
   ```sh
   export ANDROID_SDK_ROOT=/path/to/android-sdk
   export KEYSTORE_PATH=/path/to/billie-fm-debug.jks   # optional; keeps upgrade signature compatible
   ./app/build.sh
   ```
   Remember to bump `android:versionCode` and `android:versionName` in `app/AndroidManifest.xml`.
3. **Magisk module:**
   - Extract the 4 `.so` blobs from `releases/billie-fm-enabler-v2.2.zip` if not already in `magisk-module/system/`.
   - Copy the newly compiled `fm_tuner` to `magisk-module/system/bin/fm_tuner`.
   - Bump `version` and `versionCode` in `magisk-module/module.prop` and zip from inside `magisk-module/`.
4. **On-device verification:**
   ```sh
   adb shell "su -c 'getenforce && lshal | grep vendor.qti.hardware.fm@1.0::IFmHci'"
   adb shell "su -c 'dmesg | grep -iE \"tfa98xx|tfa_dev\" | tail -n 12'"
   adb shell "su -c 'logcat -d -b crash | tail -n 10'"
   ```
   Verify: `Enforcing`, `DM,FC Y` for `IFmHci/default`, both `4-0034` & `4-0035` print `tfa_dev_start success (0)`, and zero crashes.

---

## 6. Roadmap Ideas for `v4.0+`

- **Foreground Service + `MediaSession` notification** (lock-screen/shade Play, Stop, Prev/Next station controls + proper background lifecycle)
- **Audio focus & phone call handling** (auto-mute/pause on incoming calls or alarms, resume cleanly after)
- **Automatic WAV file splitting** when recording past the 4 GiB RIFF header limit (~6 hours) in `Unlimited` mode
- **Station RDS caching** (persist decoded PS names into saved stations automatically)
- **In-app Recordings browser** (list, play, share, and delete files in `Music/FM Recordings`)
- **Upstream PR** to `LineageOS/android_device_oneplus_billie` (move `IFmHci` out of `manifest-qva.xml` into a common SKU fragment, add `vendor.qti.hardware.fm@1.0-impl.so`, and enable `FM2`)
