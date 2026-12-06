#!/usr/bin/env bash
# Execução sem IDE. Rode na raiz do repositório ou de qualquer lugar (o script muda para a raiz).
#
#   run_standalone.sh middleware a|b      middleware A (principal) ou B (reserva) em modo console
#   run_standalone.sh middleware-gui a|b  idem, com painel de controle e ícone na bandeja
#   run_standalone.sh desktop             cliente Java Swing
#   run_standalone.sh python              cliente Python (PySide6)
#   run_standalone.sh web                 publica /chat, /figurinhas e /publicidade no GlassFish
#   run_standalone.sh banco up|down|status   bancos MySQL A e B (podman/docker)
#
# Configuração: config/chat.properties (clientes) e config/middleware-{a,b}.properties.
# Em outra máquina: CHAT_CONFIG=/caminho/chat.properties ou JAVA_TOOL_OPTIONS="-Dchat.<chave>=valor".
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$ROOT"
acao=${1:-help}
if [[ $# -gt 0 ]]; then shift; fi

config_cliente() {
    [[ -n ${CHAT_CONFIG:-} ]] && printf -- '-Dchat.config=%s' "$CHAT_CONFIG" || printf -- '-Dchat.config=config/chat.properties'
}

case "$acao" in
    middleware|middleware-gui)
        id=$(printf '%s' "${1:-a}" | tr 'AB' 'ab')
        [[ $id == a || $id == b ]] || { echo "Use: $0 $acao a|b" >&2; exit 1; }
        [[ $# -gt 0 ]] && shift
        modo=(); [[ $acao == middleware ]] && modo=(--cli)
        exec java "-Dchat.config=${CHAT_MIDDLEWARE_CONFIG:-config/middleware-$id.properties}" -jar dist/middleware.jar "${modo[@]}" "$@"
        ;;
    desktop)
        exec java "$(config_cliente)" -jar dist/client-desktop.jar "$@"
        ;;
    python)
        # Usa o venv do README (.venv) se existir; senão o python3 do sistema.
        PY="$ROOT/.venv/bin/python"
        [[ -x $PY ]] || PY=python3
        if ! "$PY" -c 'import PySide6, cryptography' 2>/dev/null; then
            msg="Faltam dependências do cliente Python. Rode: python3 -m venv .venv && .venv/bin/pip install -r Chat_Cliente_Python/requirements.txt"
            printf '%s\n' "$msg" >&2
            command -v notify-send >/dev/null && notify-send "Bate-papo SD" "$msg" || true  # visível também pelo atalho do menu
            exit 1
        fi
        PYTHONPATH="$ROOT/Chat_Cliente_Python${PYTHONPATH:+:$PYTHONPATH}" exec "$PY" -m chat_python "$@"
        ;;
    web)
        GLASSFISH_HOME=${GLASSFISH_HOME:-$HOME/Programs/glassfish-8.0.5/glassfish8}
        ASADMIN="$GLASSFISH_HOME/bin/asadmin"
        [[ -x "$ASADMIN" ]] || { printf 'Defina GLASSFISH_HOME para a pasta que contém bin/asadmin.\n' >&2; exit 1; }
        [[ -f dist/chat.war && -d build/figurinhas && -d build/publicidade ]] || {
            printf 'Execute scripts/build_and_package.sh antes do deploy.\n' >&2; exit 1; }
        DOMINIO=${GLASSFISH_DOMAIN:-domain1}
        if ! "$ASADMIN" list-domains | grep -F "$DOMINIO running" >/dev/null; then
            "$ASADMIN" start-domain "$DOMINIO"
        fi
        # Figurinhas e publicidade são pastas expandidas: novos arquivos são servidos sem recompilar.
        "$ASADMIN" deploy --force=true --name figurinhas --contextroot /figurinhas "$ROOT/build/figurinhas"
        "$ASADMIN" deploy --force=true --name publicidade --contextroot /publicidade "$ROOT/build/publicidade"
        "$ASADMIN" deploy --force=true --name "${GLASSFISH_CHAT_APP:-Chat_Cliente_Web-1.0-SNAPSHOT}" --contextroot /chat "$ROOT/dist/chat.war"
        printf 'Chat:        http://localhost:8080/chat/   (TLS: https://localhost:8181/chat/)\n'
        printf 'Figurinhas:  http://localhost:8080/figurinhas/\nPublicidade: http://localhost:8080/publicidade/\n'
        ;;
    banco)
        exec bash scripts/banco.sh "$@"
        ;;
    *)
        sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'
        ;;
esac
