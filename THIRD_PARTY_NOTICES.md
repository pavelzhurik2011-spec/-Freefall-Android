# Third-party notices

## sherpa-onnx

- Source: https://github.com/k2-fsa/sherpa-onnx (version v2.0.4)
- License: Apache License 2.0 — https://www.apache.org/licenses/LICENSE-2.0
- Included: the Java API in `src/com/k2fsa/sherpa/onnx/` (45 files, copied from `sherpa-onnx/java-api`).
- Modified: `LibraryUtils.java` was replaced so that on Android the native library is loaded with
  `System.loadLibrary("sherpa-onnx-jni")`. All other files are unchanged.
- Downloaded at build time (not in this repository): the arm64 native libraries
  `libsherpa-onnx-jni.so` and `libonnxruntime.so` from the sherpa-onnx v2.0.4 Android release.

## Speech models (downloaded at build time by `scripts/fetch_speech_assets.sh`)

- Wake word: `sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01`
- Voice activity detection: `silero_vad.onnx`
- Speech recognition: `sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17` (SenseVoice)

Each model is distributed by the sherpa-onnx project under its own upstream license; check the model's
release page before redistributing the APK.
