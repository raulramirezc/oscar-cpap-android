# OSCAR CPAP Pro for Android

Native Android CPAP therapy analyzer built with a **C++17 Android NDK** core (`liboscar_core.so`) and an adaptive **Jetpack Compose** UI tailored for foldables and Android tablets.

## Highlights (v1.0.0)
- **Native C++17 EDF / EDF+ Engine:** Parses standard CPAP `.edf` files (`BRP.edf`, `PLD.edf`, `SAD.edf`, and `EVE.edf` TAL annotations), normalizes units (`L/s` to `L/min`), and merges multi-file night directories.
- **High-Density LTTB Waveforms:** Real-time Largest-Triangle-Three-Buckets decimation compiled in native C++ (`-O3`) for synchronized Flow, Mask Pressure, Leak, and SpO2 tracks.
- **Adaptive Foldable & Tablet Workspace:** Split-pane layout (`>= 600 dp`) featuring a Therapy Score ring, 14-night longitudinal trends, filterable event log (`OA`/`CA`/`H`), and night overview scrubber; switches to a tabbed layout when folded.
- **Precision Inspector & Stylus Support:** Hover or drag with a stylus (or enable *Inspector*) for breath-by-breath synchronized HUD measurements.
- **Local SD Vault (Scoped Storage):** Incremental sync from USB-C CPAP SD cards (`DATALOG/`) via Android Storage Access Framework into private app storage.

## Download
Download the latest APK directly from the **[Releases](../../releases)** section.

## Build from Source
Requirements: JDK 17, Android SDK 35, Android NDK `26.3.11579264`, and CMake `3.22.1`.

```bash
gradle assembleRelease
```

## License
This project is licensed under the GNU General Public License v3.0 (GPL-3.0). See the `LICENSE` file for details.
