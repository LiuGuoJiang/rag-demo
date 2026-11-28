#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

model_cache=.cache/models
mkdir -p "$model_cache"

prepare() {
  local kind=$1
  local url=$2
  local file="$model_cache/$kind.gguf"
  if [[ ! -f "$file" ]]; then
    curl --fail --location --silent --show-error --retry 2 --max-time 900 \
      --output "$file.part" "$url"
    mv -- "$file.part" "$file"
  fi
  bash scripts/import-gguf.sh "$kind" "$file"
}

prepare embed 'https://huggingface.co/Qwen/Qwen3-Embedding-0.6B-GGUF/resolve/370f27d/Qwen3-Embedding-0.6B-Q8_0.gguf?download=true' &
embedding_job=$!
prepare chat 'https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51/qwen2.5-1.5b-instruct-q4_k_m.gguf?download=true' &
chat_job=$!
embedding_status=0
chat_status=0
wait "$embedding_job" || embedding_status=$?
wait "$chat_job" || chat_status=$?
if (( embedding_status != 0 || chat_status != 0 )); then
  printf 'Model preparation failed. See the errors above.\n' >&2
  exit 1
fi
docker compose exec -T ollama ollama list
