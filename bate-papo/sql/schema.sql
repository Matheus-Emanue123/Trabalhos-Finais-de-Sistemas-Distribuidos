-- =====================================================================
-- Banco do bate-papo (MySQL 8). Executado em CADA servidor de banco:
--   Banco A (do middleware principal) e Banco B (do middleware reserva).
-- O middleware também cria as tabelas automaticamente (CREATE IF NOT EXISTS).
-- =====================================================================
CREATE DATABASE IF NOT EXISTS chat_sd CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE chat_sd;

-- Usuário remoto usado pelo middleware (acesso pela rede: host '%').
CREATE USER IF NOT EXISTS 'chat'@'%' IDENTIFIED BY 'chat_sd_2026';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, INDEX, REFERENCES ON chat_sd.* TO 'chat'@'%';

-- Perfil de cada participante (nickname é a identidade no chat).
CREATE TABLE IF NOT EXISTS usuarios (
    nickname       VARCHAR(24)  NOT NULL PRIMARY KEY,
    avatar         VARCHAR(64)  NOT NULL,          -- arquivo em /figurinhas
    cor            CHAR(7)      NOT NULL,          -- cor do nome (#rrggbb)
    ultimo_cliente VARCHAR(16)  NULL,              -- desktop | web | python
    criado_em      BIGINT       NOT NULL,          -- epoch ms
    visto_em       BIGINT       NOT NULL,          -- "visto por último"
    senha_hash     VARCHAR(160) NULL               -- PBKDF2-HMAC-SHA256 (pbkdf2$iter$sal$hash); nunca a senha
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Mensagens: id = UUID gerado pelo cliente => idempotência (failover/replicação sem duplicar).
CREATE TABLE IF NOT EXISTS mensagens (
    id              CHAR(36)     NOT NULL PRIMARY KEY,
    seq             BIGINT       NOT NULL AUTO_INCREMENT UNIQUE,  -- ordem de chegada local
    remetente       VARCHAR(24)  NOT NULL,
    destinatario    VARCHAR(24)  NULL,             -- NULL = sala geral; nickname = privada
    tipo            VARCHAR(12)  NOT NULL,         -- texto | figurinha
    estilo          VARCHAR(8)   NOT NULL,         -- fala | grita | xinga
    texto           TEXT         NOT NULL,
    figurinha       VARCHAR(64)  NULL,
    cliente         VARCHAR(16)  NOT NULL,         -- tipo de cliente de origem
    servidor_origem CHAR(1)      NOT NULL,         -- middleware que recebeu primeiro (A/B)
    enviado_em      BIGINT       NOT NULL,         -- relógio do cliente
    criado_em       BIGINT       NOT NULL,         -- relógio do middleware (ordem exibida)
    gravado_em      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),  -- gravação NESTE banco
    INDEX idx_destinatario_criado (destinatario, criado_em),
    INDEX idx_criado (criado_em),
    CONSTRAINT fk_mensagem_remetente FOREIGN KEY (remetente) REFERENCES usuarios (nickname)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Outbox da replicação: gravada na MESMA transação da mensagem; removida quando o par confirma.
CREATE TABLE IF NOT EXISTS replicacao_pendente (
    mensagem_id CHAR(36) NOT NULL PRIMARY KEY,
    criado_em   BIGINT   NOT NULL,
    tentativas  INT      NOT NULL DEFAULT 0,
    CONSTRAINT fk_pendente_mensagem FOREIGN KEY (mensagem_id) REFERENCES mensagens (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Recibos de entrega/leitura (✓✓ cinza / ✓✓ azul). Sem FK: o recibo replicado pode chegar antes da mensagem.
-- replicar = 1 enquanto o middleware par não confirmou (repl-receipt-ack).
CREATE TABLE IF NOT EXISTS recibos (
    mensagem_id CHAR(36)    NOT NULL,
    nickname    VARCHAR(24) NOT NULL,             -- destinatário que recebeu/leu
    entregue_em BIGINT      NOT NULL,             -- chegou ao cliente dele (epoch ms)
    lida_em     BIGINT      NULL,                 -- abriu a conversa com a janela em foco
    replicar    TINYINT(1)  NOT NULL DEFAULT 0,
    PRIMARY KEY (mensagem_id, nickname),
    INDEX idx_recibos_replicar (replicar)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Consultas úteis na videoaula:
--   SELECT servidor_origem, remetente, destinatario, texto, FROM_UNIXTIME(criado_em/1000), gravado_em
--     FROM mensagens ORDER BY criado_em DESC LIMIT 20;
--   SELECT COUNT(*) FROM replicacao_pendente;
