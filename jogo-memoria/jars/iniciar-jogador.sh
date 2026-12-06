#!/usr/bin/env bash
# Linux: jogador em outro host, como "Iniciar Jogador.bat". Sobe o gateway web local ligado ao
# servidor RMI e abre o navegador.  Uso: bash iniciar-jogador.sh IP_DO_SERVIDOR [IP_DESTA_MAQUINA]
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
SERVIDOR=${1:-}
if [[ -z $SERVIDOR ]]; then
    if command -v zenity >/dev/null && [[ ! -t 0 ]]; then
        SERVIDOR=$(zenity --entry --title "Jogo da Memória" --text "IP do servidor:") || exit 1
    else
        read -rp "IP do servidor: " SERVIDOR
    fi
fi
MEUIP=()
[[ -n ${2:-} ]] && MEUIP=(--ip "$2")
java -jar memoria-rmi.jar gateway --server "$SERVIDOR" "${MEUIP[@]}" &
sleep 3
xdg-open "http://localhost:8080" >/dev/null 2>&1 || true
wait
