# Added

- Added a native binaural/HRTF spatial audio engine (`HrtfSpatialEngine` Kotlin/JNI bridge and native C++ processing) for the 8D playback path.
- Added SOFA/HRTF dataset support using `libmysofa` and the bundled `SONICOM Acoustic HRTFs 48k` dataset (`P0014_FreeFieldCompMinPhase_NoITD_48kHz.sofa`).
- Added diagnostic logging under the `SonicLabHRTF` tag so HRTF initialization and processing can be verified in Logcat/Log Fox.
- Added an in-app Apache License 2.0 dialog in `AboutScreen` and styled the third-party license viewer (`LicensesScreen`) in Monospace Light Italic.
- Added bundled third-party notices (`third_party_notices.txt`) and upstream license files (`libmysofa-license.txt`, `sonicom-hrtf-dataset-license.txt`, `llvm-libc++-license.txt`) to app assets.

### Changed

- Standardized `README.md`, `THIRD_PARTY_NOTICES.md`, and in-app license assets to reflect active HRTF/SOFA rendering, Direct Output behavior, and current project dependencies.

### Fixed

- Fixed malformed `||` syntax errors in `hrtf_engine.cpp` so native builds compile cleanly.
- Made the `FakeAudioSink` test double extensible so the frame-alignment regression test can override `handleBuffer`.
- Fixed unit-test failures caused by Android `Log` calls in the spatial audio processor.
- Fixed native HRTF engine loading so unit tests fall back safely instead of failing with `UnsatisfiedLinkError`.
- Fixed JNI `nativeProcess` signature to correctly expose the JNI environment.
- Fixed asset path resolution in `LicensesScreen` so bundled third-party notices and license files load reliably.

### Notes

- CI builds produce debug APKs for evaluation and are not signed public releases.
- Audio behavior, spatial/HRTF rendering, and Direct Output support can vary by Android version, device hardware, and source audio files.
