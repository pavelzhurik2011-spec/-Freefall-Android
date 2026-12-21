#!/bin/bash
# Download the offline speech models and sherpa-onnx native libraries that FreeFall needs.
# They are too large for git (~260 MB), so build.sh expects them in:
#   assets/models/kws/{encoder,decoder,joiner}.onnx + tokens.txt   wake word (zipformer wenetspeech 3.3M, int8)
#   assets/models/asr/model.onnx + tokens.txt                       SenseVoice zh/en int8
#   assets/models/silero_vad.onnx                                   voice activity detection
#   native/lib/<abi>/libsherpa-onnx-jni.so + libonnxruntime.so      sherpa-onnx v2.0.4 Android build
#
# Usage:  ./scripts/fetch_speech_assets.sh            (arm64-v8a only, like the released APK)
#         ABIS="arm64-v8a armeabi-v7a" ./scripts/fetch_speech_assets.sh
# Re-running is safe: finished files are skipped, downloads are cached in ~/.cache/freefall-speech.
set -euo pipefail
cd "$(dirname "$0")/.."

SHERPA_VER=v2.0.4
BASE=https://github.com/k2-fsa/sherpa-onnx/releases/download
ABIS=${ABIS:-arm64-v8a}
KWS=sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01
KWS_TAG=epoch-12-avg-2-chunk-16-left-64
ASR=sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17

CACHE=${CACHE:-$HOME/.cache/freefall-speech}   # outside build/, which build.sh wipes
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$CACHE" assets/models/kws assets/models/asr

fetch() {  # fetch URL -> $CACHE/<name>
  local url=$1 out="$CACHE/$(basename "$1")"
  if [ -s "$out" ]; then echo "  cached  $(basename "$out")"; return; fi
  echo "  download $(basename "$out")"
  curl -fL -# --retry 3 --retry-delay 3 -o "$out.part" "$url"
  mv "$out.part" "$out"
}

echo "== wake word model"
if [ ! -s assets/models/kws/joiner.onnx ]; then
  fetch "$BASE/kws-models/$KWS.tar.bz2"
  tar xjf "$CACHE/$KWS.tar.bz2" -C "$TMP"
  cp "$TMP/$KWS/encoder-$KWS_TAG.int8.onnx" assets/models/kws/encoder.onnx
  cp "$TMP/$KWS/decoder-$KWS_TAG.int8.onnx" assets/models/kws/decoder.onnx
  cp "$TMP/$KWS/joiner-$KWS_TAG.int8.onnx"  assets/models/kws/joiner.onnx
  cp "$TMP/$KWS/tokens.txt"                 assets/models/kws/tokens.txt
fi

echo "== speech recognition model (SenseVoice, ~160 MB download)"
if [ ! -s assets/models/asr/model.onnx ]; then
  fetch "$BASE/asr-models/$ASR.tar.bz2"
  tar xjf "$CACHE/$ASR.tar.bz2" -C "$TMP" "$ASR/model.int8.onnx" "$ASR/tokens.txt"
  cp "$TMP/$ASR/model.int8.onnx" assets/models/asr/model.onnx
  cp "$TMP/$ASR/tokens.txt"      assets/models/asr/tokens.txt
fi

echo "== voice activity detection"
if [ ! -s assets/models/silero_vad.onnx ]; then
  fetch "$BASE/asr-models/silero_vad.onnx"
  cp "$CACHE/silero_vad.onnx" assets/models/silero_vad.onnx
fi

echo "== native libraries ($SHERPA_VER: $ABIS)"
need=0
for abi in $ABIS; do [ -s "native/lib/$abi/libsherpa-onnx-jni.so" ] || need=1; done
if [ $need = 1 ]; then
  fetch "$BASE/$SHERPA_VER/sherpa-onnx-$SHERPA_VER-android.tar.bz2"
  tar xjf "$CACHE/sherpa-onnx-$SHERPA_VER-android.tar.bz2" -C "$TMP" ./jniLibs
  for abi in $ABIS; do
    [ -d "$TMP/jniLibs/$abi" ] || { echo "unknown ABI: $abi" >&2; exit 1; }
    mkdir -p "native/lib/$abi"
    cp "$TMP/jniLibs/$abi/libsherpa-onnx-jni.so" "$TMP/jniLibs/$abi/libonnxruntime.so" "native/lib/$abi/"
  done
fi

echo "== check"
for f in kws/encoder.onnx kws/decoder.onnx kws/joiner.onnx kws/tokens.txt asr/model.onnx asr/tokens.txt silero_vad.onnx; do
  [ -s "assets/models/$f" ] || { echo "missing assets/models/$f" >&2; exit 1; }
done
du -sh assets/models native
echo "done. Downloads are cached in $CACHE (safe to delete)."
