#!/usr/bin/env bash
# Sobe os dois servidores MySQL da demonstração em contêineres (podman ou docker):
#   chat-db-a  -> porta 3306 (banco do middleware A, principal)
#   chat-db-b  -> porta 3307 (banco do middleware B, reserva)
# Em hosts separados, rode "banco.sh up a" num host e "banco.sh up b" no outro.
# Uso: banco.sh up [a|b] | down [a|b] | status | sql a|b ["consulta"] | limpar [a|b]
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
MOTOR=${CONTAINER_ENGINE:-$(command -v podman || command -v docker)}
IMAGEM=${MYSQL_IMAGE:-docker.io/library/mysql:8.4}
SENHA_ROOT=${MYSQL_ROOT_PASSWORD:-root_sd_2026}
acao=${1:-status}; alvo=${2:-ab}

porta() { [[ $1 == a ]] && echo 3306 || echo 3307; }

subir() {
    local id=$1 nome="chat-db-$1"
    if "$MOTOR" container exists "$nome" 2>/dev/null || "$MOTOR" ps -a --format '{{.Names}}' | grep -qx "$nome"; then
        "$MOTOR" start "$nome" >/dev/null
    else
        "$MOTOR" run -d --name "$nome" -p "$(porta "$id"):3306" \
            -e MYSQL_ROOT_PASSWORD="$SENHA_ROOT" -e MYSQL_DATABASE=chat_sd \
            -e MYSQL_USER=chat -e MYSQL_PASSWORD=chat_sd_2026 \
            -v "$ROOT/sql/schema.sql:/docker-entrypoint-initdb.d/01-schema.sql:ro,Z" \
            "$IMAGEM" --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci >/dev/null
    fi
    printf 'Aguardando %s (porta %s)' "$nome" "$(porta "$id")"
    for _ in $(seq 1 90); do
        if "$MOTOR" exec "$nome" mysql -uchat -pchat_sd_2026 -h127.0.0.1 -e 'SELECT 1' chat_sd >/dev/null 2>&1; then
            printf ' pronto.\n'; return 0
        fi
        printf '.'; sleep 1
    done
    printf ' tempo esgotado; veja: %s logs %s\n' "$MOTOR" "$nome" >&2; return 1
}

case "$acao" in
    up)     [[ $alvo == *a* ]] && subir a; [[ $alvo == *b* ]] && subir b; true ;;
    down)   for id in a b; do [[ $alvo == *$id* ]] && "$MOTOR" stop "chat-db-$id" >/dev/null && echo "chat-db-$id parado"; done; true ;;
    status) "$MOTOR" ps -a --filter name=chat-db --format '{{.Names}}  {{.Status}}  {{.Ports}}' ;;
    limpar) for id in a b; do [[ $alvo == *$id* ]] && "$MOTOR" exec -i "chat-db-$id" mysql -uchat -pchat_sd_2026 chat_sd \
                -e 'SET FOREIGN_KEY_CHECKS=0; TRUNCATE replicacao_pendente; TRUNCATE recibos; TRUNCATE mensagens; TRUNCATE usuarios; SET FOREIGN_KEY_CHECKS=1;' \
                2>/dev/null && echo "chat-db-$id esvaziado"; done; true ;;
    sql)    "$MOTOR" exec -i "chat-db-${alvo}" mysql -uchat -pchat_sd_2026 chat_sd ${3:+-e "$3"} ;;
    *)      echo "Uso: $0 up [a|b] | down [a|b] | status | sql a|b [\"consulta\"] | limpar [a|b]"; exit 1 ;;
esac
