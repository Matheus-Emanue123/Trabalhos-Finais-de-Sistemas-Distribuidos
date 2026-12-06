#!/usr/bin/env bash
# Instala os atalhos do menu (atalhos/*.desktop) apontando para ESTA cópia do repositório.
# Os arquivos em atalhos/ são modelos: @RAIZ@ é trocado pelo caminho real.
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
DESTINO=${XDG_DATA_HOME:-$HOME/.local/share}/applications
mkdir -p "$DESTINO"
for modelo in "$ROOT"/atalhos/*.desktop; do
    sed "s|@RAIZ@|$ROOT|g" "$modelo" > "$DESTINO/bate-papo-sd-$(basename "$modelo")"
    printf 'Instalado %s\n' "$DESTINO/bate-papo-sd-$(basename "$modelo")"
done
