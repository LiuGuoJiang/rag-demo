#!/usr/bin/env bash
set -euo pipefail

case "${1:-}" in
  embed)
    tag=qwen3-embedding:0.6b
    sha=06507c7b42688469c4e7298b0a1e16deff06caf291cf0a5b278c308249c3e439
    ;;
  chat)
    tag=qwen2.5:1.5b
    sha=6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e
    ;;
  *)
    printf 'Usage: bash import-gguf.sh embed|chat /path/to/model.gguf\n' >&2
    exit 2
    ;;
esac

model_kind=$1
gguf=${2:?Model file required}
actual=$(shasum -a 256 "$gguf" | cut -d ' ' -f 1)
if [[ "$actual" != "$sha" ]]; then
  printf 'SHA-256 mismatch for %s\n' "$tag" >&2
  exit 1
fi

docker compose cp "$gguf" "ollama:/tmp/$model_kind.gguf"
docker compose cp "models/$model_kind.Modelfile" "ollama:/tmp/$model_kind.Modelfile"
docker compose exec -T ollama ollama create "$tag" -f "/tmp/$model_kind.Modelfile"
docker compose exec -T ollama rm "/tmp/$model_kind.gguf" "/tmp/$model_kind.Modelfile"
