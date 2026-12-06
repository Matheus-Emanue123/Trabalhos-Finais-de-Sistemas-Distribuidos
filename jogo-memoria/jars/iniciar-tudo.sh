#!/usr/bin/env bash
# Linux: servidor + gateway neste host (console) e abre o jogo no navegador, como "Iniciar Tudo.bat".
# Em rede, passe o IP desta máquina:  bash iniciar-tudo.sh 192.168.1.2
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
IP=()
[[ -n ${1:-} ]] && IP=(--ip "$1")
java -jar memoria-rmi.jar all "${IP[@]}" &
sleep 4
xdg-open "http://localhost:8080" >/dev/null 2>&1 || true
wait
