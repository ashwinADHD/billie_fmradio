# billie FM Radio — OnePlus Nord N10 5G (`billie`, LineageOS 24.0)

Offline, over-the-air **stereo hardware FM radio** — supporting **both dual built-in speakers and 3.5mm headphones** — for the **OnePlus Nord N10 5G** (`billie` / `OnePlusN10`, Snapdragon 690 / SM6350) running **LineageOS 24.0 (Android 17)** with **SELinux Enforcing** and **zero modifications to `/system` or `/vendor`**.

> ### Simple Phone-Only Download & Install (No Computer / No ADB Needed)
> 1. **Download both files directly on your phone:**
>    - **Magisk Module (.zip):** [Download `billie-fm-enabler-v2.2.zip`](https://github.com/ashwinADHD/billie_fmradio/raw/main/releases/billie-fm-enabler-v2.2.zip)
>    - **FM Radio App (.apk):** [Download `billie-fm-radio-v3.4.apk`](https://github.com/ashwinADHD/billie_fmradio/raw/main/releases/billie-fm-radio-v3.4.apk)
> 2. Open **Magisk** → **Modules** → **Install from storage** → pick `billie-fm-enabler-v2.2.zip` → **Reboot** *(required after both fresh installs and updates so Magisk mounts the latest `fm_tuner` binary)*.
> 3. Tap `billie-fm-radio-v3.4.apk` to install **FM Radio**.
> 4. **Enable Superuser for FM Radio (required for FM tuning, loudspeaker output & recording):**
>    - Open **Magisk** → **Superuser** tab → toggle **`FM Radio`** **ON**.
>    - *(Optional, recommended)* Tap **`FM Radio`** in the Superuser list and turn **Notifications OFF** for silent background grants (no popup toasts).
> 5. Plug in any **3.5mm cable/headphones** (used as the antenna — **Speaker** mode works even with a cable plugged in), open **FM Radio**, and tap **Turn On** or **Auto Scan**.

---

## Findings & Root Cause Analysis

Although the OnePlus Nord N10 5G ships without a user-facing FM app, we confirmed directly on hardware that the FM receiver and 3.5mm antenna path **are physically wired and functional**. In fact, almost the entire FM stack is **already present** in `LineageOS/android_device_oneplus_billie` (`lineage-24.0`) and `OnePlusOSS/android_kernel_oneplus_sm6350`:

| Layer | Status on LineageOS 24.0 (`billie`) |
| --- | --- |
| **Hardware & RF Antenna** | **Working** — Qualcomm **Cherokee 3.2** (`crbtfw32.tlv` / `WCN399x`), 3.5mm jack wired as FM antenna (confirmed real stereo stations at `-82 dBm` with clean ±100 kHz skirts) |
| **Kernel** | **Already enabled** — `CONFIG_BTFM_SLIM_WCN3990=y`, `BTFM_FM_SLIM_TX` DAI, live `00-37: SLIMBUS_8 Hostless` PCM |
| **Audio Policy & Mixer** | **Already configured** — `AUDIO_DEVICE_OUT_FM`, `AUDIO_DEVICE_IN_FM_TUNER`, `play-fm`, `play-fm headphones`, `capture-fm` |
| **BT/FM Service** | **Already linked** — `/vendor/bin/hw/android.hardware.bluetooth@1.0-service-qti` links `vendor.qti.hardware.fm@1.0.so` and calls `registerPassthroughServiceImplementation` (`Registering FM Service`) |
| **Missing #1: HAL impl** | `/vendor/lib64/hw/vendor.qti.hardware.fm@1.0-impl.so` and `system_ext` Helium libs (`fm_helium.so`, `libfm-hci.so`, `vendor.qti.hardware.fm@1.0.so`) are omitted |
| **Missing #2: VINTF SKU bug** | `vendor.qti.hardware.fm@1.0::IFmHci/default` is only declared in `/odm/etc/vintf/manifest.xml` (`manifest-qva.xml`), **not** in the SKU manifests (`manifest_2.xml`, `manifest_8.xml`, `manifest_10.xml`). On SKU `2` devices, `hwservicemanager` refuses to register `IFmHci/default`. |

### Additional Runtime Discoveries
1. **Dual `tfa98xx` speaker amps (`4-0034` & `4-0035`):** For **both** speakers to start cleanly via `MultiMedia1` (`TERT_MI2S_RX`), you must set `TERT_MI2S_RX Format = S24_LE` **and** `TFA_CHIP_SELECTOR = 0` (not `3`).
2. **Android 17 `LD_LIBRARY_PATH`:** `fm_helium.so` depends on `libnativehelper.so`, which lives in `/apex/com.android.art/lib64/` on Android 17. Launchers must pass:
   ```sh
   LD_LIBRARY_PATH=/system_ext/lib64:/system/lib64:/apex/com.android.art/lib64
   ```
3. **No `/dev/radio0` needed:** Qualcomm's **Helium** architecture uses Bluetooth/FM **HCI** via `vendor.qti.hardware.fm@1.0::IFmHci/default` — not legacy V4L2 `radio-iris`.

---

## Features (`billie-fm-radio-v3.4.apk`)

- **Zero `INTERNET` & zero `RECORD_AUDIO` permissions** — 100% offline hardware tuner; cannot record microphone audio
- **Material 3 Expressive / Android 17 UI** — live Monet dynamic colors (`android.R.color.system_*`), tonal surfaces, full-capsule pills, native touch ripples, 5-bar signal strength indicator, and predictive back support
- **Analog sliding dial + `‹`/`›` 0.1 MHz steppers** with station markers
- **Smart Auto Scan** — standard FM peak selection (`±200 kHz` adjacent-skirt deduplication, sorted by ascending frequency) with adjustable **`Strong` (`≥ -92 dBm`) / `Normal` (`≥ -99 dBm`) / `All` (`≥ -106 dBm`)** filter
- **Manual frequency entry** (`87.5–108.0 MHz`) for weak/minor stations skipped by auto-scan
- **Speaker & Headphones output toggle** — play out of the **dual built-in speakers** even with a 3.5mm cable plugged in as the antenna
- **Safe Saved Stations management** — `Select` mode hides all destructive **`✕`** and **`Clear All`** buttons during normal listening to prevent accidental deletes; supports individual and bulk delete + custom names + RDS auto-fill
- **Live FM Recording** — raw 48 kHz 16-bit stereo PCM straight from `SLIM_8_TX` (`MultiMedia2`) to `Internal storage/Music/FM Recordings/` (~11.52 MB/min, ~691 MB/hr), works identically in Speaker/Headphones/Muted modes, default **`30 min`** limit toggleable to **`60 min`** or **`Unlimited`** (4 GiB / ~6 hr per single WAV file)
- **Clean zero-buzz Turn Off** — mutes, closes ALSA PCMs, powers down both `tfa98xx` speaker amps & headphone DAC, and disables the Cherokee FM chip
- **Single persistent `su` session** — requests root once per session instead of spawning `su -c` repeatedly (works great with Magisk **Notification: OFF** silent background grants)

---

## Installation

1. **Install Magisk module:** Flash [`releases/billie-fm-enabler-v2.2.zip`](releases/billie-fm-enabler-v2.2.zip) in Magisk Manager and **reboot**.
   - Verify after reboot:
     ```sh
     adb shell "su -c 'lshal | grep vendor.qti.hardware.fm@1.0::IFmHci'"
     ```
     You should see `DM,FC Y vendor.qti.hardware.fm@1.0::IFmHci/default`.
2. **Install the app:** Install [`releases/billie-fm-radio-v3.4.apk`](releases/billie-fm-radio-v3.4.apk).
3. **Plug in a 3.5mm cable/headphones** as the FM antenna (even a damaged cable works when using **Speaker** mode).
4. Open **FM Radio**, tap **Turn On** or **Auto Scan**, and **grant root** in Magisk when prompted.
   - *Tip:* In **Magisk → Superuser → FM Radio**, turn **Notifications OFF** for silent background grants.
5. **LineageOS OTA Updates:** Because the module lives in `/data/adb/modules/billie-fm-enabler`, OTA updates do **not** wipe it (just keep using Magisk's **Install to Inactive Slot (After OTA)** before rebooting).

### Optional CLI Usage (`fm_tuner`)
```sh
su -c 'LD_LIBRARY_PATH=/system_ext/lib64:/system/lib64:/apex/com.android.art/lib64 fm_tuner scan'
su -c 'LD_LIBRARY_PATH=/system_ext/lib64:/system/lib64:/apex/com.android.art/lib64 fm_tuner speaker 102300 0 55'
su -c 'LD_LIBRARY_PATH=/system_ext/lib64:/system/lib64:/apex/com.android.art/lib64 fm_tuner headphones 102300 0 55'
su -c 'fm_tuner stop'
```

*(A lightweight offline WebUI is also included in the module's `webroot/` for KSUWebUIStandalone / MMRL / WebUI X users.)*

---

## Hardware Limitations

- **No HD Radio (`HD1`/`HD2`/`HD3`):** The Qualcomm `WCN399x` / Cherokee chip is an analog-only wideband FM receiver; it lacks an IBOC/OFDM digital demodulator.
- **No Police / Emergency Radio:** Hardware is limited to commercial FM broadcast bands (`87.5–108.0 MHz` wideband FM). Public-safety bands (VHF/UHF/700–800 MHz, P25/TETRA/DMR) require external hardware such as a USB-C RTL-SDR dongle.
- **RDS Availability:** `fm_tuner` enables and decodes RDS PS/RT, but not all local stations broadcast RDS metadata.
- **Blob Version Match:** The `.so` blobs in `billie-fm-enabler-v2.2.zip` are verified against **LineageOS 24.0 (`billie`, Android 17)** (6/6 exact `DataHandler` symbol match against `android.hardware.bluetooth@1.0-impl-qti.so`). Users on older LineageOS branches should extract matching `cherokee` blobs from their matching `sm6150-common` branch.

---

## Upstream Fix Guide (`LineageOS/android_device_oneplus_billie`)

To enable native FM radio (`FM2`) for all `billie` users without Magisk:
1. Move `vendor.qti.hardware.fm@1.0::IFmHci/default` out of `manifest-qva.xml` into a common VINTF fragment loaded across **all** SKUs (`2`, `8`, `10`).
2. Add `vendor.qti.hardware.fm@1.0-impl.so` to `proprietary-files.txt` (compatible `cherokee` `lineage-24.0` build).
3. Include `FM2`, `fm_helium`, `libfm-hci`, `libqcomfm_jni`, and `qcom.fmradio` (`android_vendor_qcom_opensource_fm-commonsys`) in `device.mk`.

---

## Security & Architecture Notes (`fm_tuner.c`)

- Root control FIFO (`/data/local/tmp/fm_tuner.cmd`) is restricted to **`0600`** (root-only).
- Recording paths are validated with `is_safe_rec_path()` (no `..`, restricted to `/sdcard/Music/` or `/data/local/tmp/`).
- RDS state (`g_rds_ps`/`g_rds_rt`) is guarded with `g_rds_lock`.
- WAV recording enforces `< 4 GiB` RIFF size limit and triggers `MEDIA_SCANNER_SCAN_FILE` on stop.

---

## Building From Source

### Working From Another Machine
You can clone this repository on any machine and continue development immediately:
```sh
git clone https://github.com/ashwinADHD/billie_fmradio.git
cd billie_fmradio
```

1. **Signing keystore (for seamless APK updates):**
   - Signing keystores (`*.jks`, `*.keystore`) are intentionally gitignored and **never** pushed to GitHub.
   - To build future APKs that **install directly over `v3.4`** without forcing users to uninstall first, copy your private keystore to the new machine securely and pass it via `KEYSTORE_PATH` (and `KEYSTORE_PASS` if changed):
     ```sh
     export KEYSTORE_PATH=/path/to/billie-fm-debug.jks
     export KEYSTORE_PASS=your_password
     ```
   - If `KEYSTORE_PATH` is omitted, `app/build.sh` generates a fresh keystore automatically (users updating across different keys must uninstall the old APK first).
2. **Repackaging the Magisk module:**
   - The 4 verified `.so` blobs (`vendor.qti.hardware.fm@1.0-impl.so`, `fm_helium.so`, `libfm-hci.so`, `vendor.qti.hardware.fm@1.0.so`) are already bundled inside `releases/billie-fm-enabler-v2.2.zip` — extract them into `magisk-module/system/` whenever you update `fm_tuner` or the scripts and re-zip.

### Android APK (`app/`)
```sh
export ANDROID_SDK_ROOT=/path/to/android-sdk   # platforms;android-35 + build-tools;35.0.0
chmod +x app/build.sh
./app/build.sh
```

### Native Daemon (`daemon/fm_tuner.c`)
Compile on-device with Termux `clang` (or Android NDK `aarch64-linux-android29-clang`):
```sh
clang -O2 -Wall -Wextra -pthread -o fm_tuner daemon/fm_tuner.c -ldl
```

---

## Repository Structure

```text
app/            # Android 17 Material 3 Expressive app source + reproducible build.sh
daemon/         # Hardened C TinyALSA + Qualcomm Helium FM daemon (fm_tuner.c)
magisk-module/  # Magisk module scripts, VINTF manifest fragment, and offline WebUI
releases/       # Ready-to-install Magisk module (.zip) and signed APK (.apk)
DEVELOPMENT.md  # Full architecture, quirk notes, and handoff guide for developers / AI agents
```

> **For future developers & AI coding agents:** Read [`DEVELOPMENT.md`](DEVELOPMENT.md) first for the full technical rationale, hardware quirks (`tfa98xx`, SKU VINTF, Android 17 `LD_LIBRARY_PATH`, persistent `su` shell), and release checklist.

## Credits & License

- Compatible `cherokee` `lineage-24.0` FM HAL libraries (`vendor.qti.hardware.fm@1.0-impl.so`, `fm_helium.so`, `libfm-hci.so`, `vendor.qti.hardware.fm@1.0.so`) sourced from [`TheMuppets/proprietary_vendor_xiaomi_sm6150-common`](https://github.com/TheMuppets/proprietary_vendor_xiaomi_sm6150-common) (`lineage-24.0`).
- Open-source Qualcomm FM reference: [`LineageOS/android_vendor_qcom_opensource_fm-commonsys`](https://github.com/LineageOS/android_vendor_qcom_opensource_fm-commonsys).
- Source code in this repository is licensed under the terms in [`LICENSE`](LICENSE).
