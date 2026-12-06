#!/usr/bin/env bash
# Linux: abre o PAINEL do servidor (middleware RMI), como "Iniciar Servidor.bat".
# Marque "Gateway web neste host" no painel para jogar desta máquina também.
# Sem interface gráfica: bash iniciar-servidor.sh server --ip SEU_IP
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
exec java -jar memoria-rmi.jar "$@"
