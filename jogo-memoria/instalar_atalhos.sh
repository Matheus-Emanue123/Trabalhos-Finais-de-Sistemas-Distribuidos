#!/usr/bin/env bash
# Linux: instala no menu de aplicativos os atalhos de atalhos/*.desktop apontando para ESTA cópia.
# Os arquivos em atalhos/ são modelos: @RAIZ@ é trocado pelo caminho real da pasta jogo-memoria.
set -euo pipefail
RAIZ=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
DESTINO=${XDG_DATA_HOME:-$HOME/.local/share}/applications
mkdir -p "$DESTINO"
for modelo in "$RAIZ"/atalhos/*.desktop; do
    sed "s|@RAIZ@|$RAIZ|g" "$modelo" > "$DESTINO/jogo-memoria-$(basename "$modelo")"
    printf 'Instalado %s\n' "$DESTINO/jogo-memoria-$(basename "$modelo")"
done
