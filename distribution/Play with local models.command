#!/bin/zsh
# Optional checkout-local launcher for Apple Silicon. Leaves saved desktop preferences alone.
set -euo pipefail
umask 077
here="${0:A:h}"
[[ "${here:t}" == dist ]] && here="${here:h}"
app="$here/dist/Olympus.app"
runtime="${here:h}/.work/inference"
if [[ ! -x "$app/Contents/MacOS/olympus-desktop" || ! -x "$runtime/bin/ollama" ]]; then
  echo "This shortcut needs the Apple Silicon app and local model cache in the original Olympus checkout."
  exit 1
fi
cd "$runtime"
export OLLAMA_HOST=127.0.0.1:11434
export OLLAMA_MODELS="$runtime/models"
export OLLAMA_NO_CLOUD=1
export OLLAMA_CONTEXT_LENGTH=4096
export OLLAMA_KEEP_ALIVE=10m
export OLLAMA_NUM_PARALLEL=2
export OLLAMA_MAX_LOADED_MODELS=2
if /usr/bin/nc -z -G 1 127.0.0.1 11434 2>/dev/null; then
  echo "Port 11434 is already in use. Open Olympus.app directly to choose models from your running Ollama service."
  exit 1
fi
HOME="$runtime/home" "$runtime/bin/ollama" serve >"$runtime/desktop.log" 2>&1 &
daemon=$!
function stop_private_ollama() {
  kill -TERM "$daemon" 2>/dev/null || true
  wait "$daemon" 2>/dev/null || true
}
trap stop_private_ollama EXIT
trap 'exit 130' INT TERM HUP
for attempt in {1..60}; do
  kill -0 "$daemon" 2>/dev/null || { echo "Could not start Ollama. See .work/inference/desktop.log"; exit 1; }
  if /usr/bin/curl --noproxy '*' --max-time 1 -fsS http://127.0.0.1:11434/api/version >/dev/null 2>&1; then break; fi
  sleep 0.25
done
for model in 'qwen3:0.6b' 'qwen2.5:1.5b'; do
  HOME="$runtime/home" "$runtime/bin/ollama" show "$model" >/dev/null || { echo "Missing local model $model"; exit 1; }
done
if [[ "${1:-}" == --crew ]]; then
  shift
  cd "${here:h}"
  export JAVA_HOME
  JAVA_HOME=$(/usr/libexec/java_home -v 25)
  "$app/Contents/Resources/runtime/bin/node" scripts/visit.mjs "$@"
  exit $?
fi
echo "Olympus • local AI only • leave this window open until you quit the app"
echo "First launch defaults to Qwen3 for Atlas and Qwen2.5 for Athena. Your saved provider settings take precedence."
if [[ "${1:-}" == --check ]]; then exit 0; fi
/usr/bin/open -W "$app" --env OLYMPUS_MODEL=qwen3:0.6b \
    --env 'OLYMPUS_MODELS={"Athena":"qwen2.5:1.5b","Hephaestus":"qwen2.5:1.5b"}'
