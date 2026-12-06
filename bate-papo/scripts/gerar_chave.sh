#!/usr/bin/env bash
# Gera a chave simétrica AES-256 (32 bytes do CSPRNG do sistema, em Base64).
# A MESMA chave deve ser copiada para todos os hosts (middlewares, GlassFish, clientes)
# por um meio fora da rede do chat (pendrive, scp). Nunca versione config/chave.aes.
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
ARQUIVO="$ROOT/config/chave.aes"
if [[ -f "$ARQUIVO" && "${1:-}" != "--forcar" ]]; then
    printf 'Chave já existe em %s (use --forcar para substituir).\n' "$ARQUIVO"
    exit 0
fi
umask 077
head -c 32 /dev/urandom | base64 > "$ARQUIVO"
printf 'Chave AES-256 gerada em %s\n' "$ARQUIVO"
