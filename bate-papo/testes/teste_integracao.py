#!/usr/bin/env python3
"""Teste de integração ponta a ponta (sem interface gráfica).

Pré-requisitos: bancos no ar (scripts/banco.sh up) e artefatos gerados
(scripts/build_and_package.sh). O teste sobe os middlewares A e B, conecta clientes
"desktop" e "python" pelo protocolo real (JSON + AES-GCM) e verifica:

 1. troca de mensagens entre tipos de cliente diferentes (sala geral e privada);
 2. gravação no banco A e replicação contínua para o banco B (ack com replicado=true);
 3. idempotência: reenvio do mesmo UUID não duplica registros;
 4. rejeição de pacote adulterado e de chave errada (tag GCM);
 5. publicidade por multicast (aviso cifrado recebido);
 6. coletor de logs (envelope cifrado gravado em arquivo);
 7. failover: A é morto, clientes migram sozinhos para B e continuam conversando;
 8. retorno de A: pendências de B são replicadas para o banco A (convergência).

Uso: python3 testes/teste_integracao.py
"""
from __future__ import annotations

import json
import os
import queue
import shutil
import signal
import socket
import struct
import subprocess
import sys
import time
import uuid
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(RAIZ / "Chat_Cliente_Python"))

from chat_python.configuracao import Configuracao  # noqa: E402
from chat_python.conexao import CONECTADO, ConexaoChat, aguardar  # noqa: E402
from chat_python.protocolo import CanalSeguro, Cripto, ErroSeguranca, Mensagem, pacote  # noqa: E402
from chat_python.publicidade import ReceptorPublicidade  # noqa: E402
from chat_python.telemetria import registrar_erro  # noqa: E402

MOTOR = shutil.which("podman") or shutil.which("docker")
SUFIXO = uuid.uuid4().hex[:5]
RESULTADOS: list[tuple[str, bool, str]] = []


def verificar(nome: str, condicao: bool, detalhe: str = "") -> bool:
    RESULTADOS.append((nome, condicao, detalhe))
    print(("  PASS " if condicao else "  FALHA ") + nome + (f"  ({detalhe})" if detalhe else ""), flush=True)
    return condicao


def sql(banco: str, consulta: str) -> str:
    saida = subprocess.run([MOTOR, "exec", f"chat-db-{banco}", "mysql", "-N", "-uchat", "-pchat_sd_2026", "chat_sd",
                            "-e", consulta], capture_output=True, text=True, check=True)
    return saida.stdout.strip()


def contar(banco: str, id_mensagem: str) -> int:
    return int(sql(banco, f"SELECT COUNT(*) FROM mensagens WHERE id='{id_mensagem}'") or 0)


def iniciar_middleware(nome: str) -> subprocess.Popen:
    jar = RAIZ / "dist" / "middleware.jar"
    log = open(RAIZ / "build" / f"teste-middleware-{nome.lower()}.log", "w")
    processo = subprocess.Popen(["java", f"-Dchat.config=config/middleware-{nome.lower()}.properties",
                                 "-Djava.awt.headless=true", "-jar", str(jar), "--cli"],
                                cwd=RAIZ, stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT)
    porta = 6661 if nome == "A" else 7661
    limite = time.time() + 20
    while time.time() < limite:
        try:
            socket.create_connection(("127.0.0.1", porta), timeout=0.5).close()
            return processo
        except OSError:
            time.sleep(0.3)
    raise RuntimeError(f"Middleware {nome} não subiu; veja build/teste-middleware-{nome.lower()}.log")


SENHA = "senha-de-teste"


class Cliente:
    def __init__(self, nick: str, tipo: str, cripto: Cripto, config: Configuracao, senha: str = SENHA):
        servico = {"desktop": "middleware.desktop", "python": "middleware.terceiros", "web": "middleware.web"}[tipo]
        self.nick = nick
        self.recebidos: "queue.Queue[dict]" = queue.Queue()
        self.estado = None
        self.servidor = None
        self.conexao = ConexaoChat(config.lista(servico), cripto,
                                   lambda: pacote("hello", cliente=tipo, senha=senha,
                                                  usuario={"nick": nick, "avatar": "homem.png", "cor": "#1f7aec"}),
                                   self.recebidos.put, self._estado)

    def _estado(self, estado, servidor, endereco, detalhe):
        self.estado = estado
        if estado == CONECTADO:
            self.servidor = servidor

    def esperar(self, op: str, filtro=lambda p: True, segundos: float = 8) -> dict | None:
        limite = time.time() + segundos
        while time.time() < limite:
            try:
                recebido = self.recebidos.get(timeout=0.2)
            except queue.Empty:
                continue
            if recebido.get("op") == op and filtro(recebido):
                return recebido
        return None


def main() -> int:
    if not (RAIZ / "dist" / "middleware.jar").exists():
        print("Gere os artefatos antes: bash scripts/build_and_package.sh")
        return 2
    config = Configuracao()
    cripto = Cripto.de_configuracao(config)
    processos: dict[str, subprocess.Popen] = {}
    clientes: list[Cliente] = []
    try:
        print("== Subindo middlewares A (principal) e B (reserva)")
        processos["A"] = iniciar_middleware("A")
        processos["B"] = iniciar_middleware("B")
        time.sleep(3)  # links de replicação

        ana = Cliente(f"Ana{SUFIXO}", "python", cripto, config)
        bia = Cliente(f"Bia{SUFIXO}", "desktop", cripto, config)
        caio = Cliente(f"Caio{SUFIXO}", "web", cripto, config)
        clientes = [ana, bia, caio]
        for c in clientes:
            c.conexao.iniciar()
        verificar("clientes conectam no principal A",
                  aguardar(lambda: all(c.servidor == "A" for c in clientes), 10),
                  ", ".join(f"{c.nick}->{c.servidor}" for c in clientes))

        print("== Sala geral entre tipos de cliente diferentes")
        m1 = Mensagem(de=ana.nick, texto="Olá do cliente Python 🐍", estilo="fala")
        ana.conexao.enviar_mensagem(m1)
        ack = ana.esperar("ack", lambda p: p.get("id") == m1.id)
        verificar("ack após gravar no banco", bool(ack and ack.get("ok")), str(ack))
        verificar("ack indica replicação síncrona no banco B", bool(ack and ack.get("replicado")))
        verificar("desktop recebe mensagem do Python", bia.esperar("message", lambda p: p["msg"]["id"] == m1.id) is not None)
        verificar("web recebe mensagem do Python", caio.esperar("message", lambda p: p["msg"]["id"] == m1.id) is not None)
        verificar("mensagem gravada no banco A", contar("a", m1.id) == 1)
        verificar("mensagem replicada no banco B", aguardar(lambda: contar("b", m1.id) == 1, 5))

        print("== Mensagem privada")
        m2 = Mensagem(de=bia.nick, para=ana.nick, texto="segredo", estilo="grita")
        bia.conexao.enviar_mensagem(m2)
        verificar("destinatário recebe a privada", ana.esperar("message", lambda p: p["msg"]["id"] == m2.id) is not None)
        verificar("terceiro NÃO recebe a privada", caio.esperar("message", lambda p: p["msg"]["id"] == m2.id, 2) is None)

        print("== Remetente forjado é corrigido pelo middleware")
        m3 = Mensagem(de="Impostor", texto="tentando me passar por outro")
        caio.conexao.enviar_mensagem(m3)
        recebida = ana.esperar("message", lambda p: p["msg"]["id"] == m3.id)
        verificar("campo 'de' vem da sessão autenticada", bool(recebida and recebida["msg"]["de"] == caio.nick))

        print("== Idempotência (mesmo UUID reenviado)")
        caio.conexao.enviar(pacote("send", msg=m3.para_json()))
        caio.esperar("ack", lambda p: p.get("id") == m3.id)
        verificar("sem duplicata no banco A", contar("a", m3.id) == 1)
        verificar("sem duplicata no banco B", aguardar(lambda: contar("b", m3.id) == 1, 3))

        print("== Segurança AES-GCM")
        def encerrada_pelo_servidor(sock_teste) -> bool:
            sock_teste.settimeout(5)
            try:
                while sock_teste.recv(4096):
                    pass  # descarta o que vier (nonce do handshake) até o servidor fechar
                return True
            except ConnectionResetError:
                return True
            except OSError:  # timeout: o servidor manteve a conexão aberta
                return False

        sock = socket.create_connection(("127.0.0.1", 6667), timeout=5)
        envelope = bytearray(cripto.cifrar('{"op":"nonce","nonce":"AAAAAAAAAAAAAAAAAAAAAA=="}', "chat|hs2|x").encode())
        envelope[-5] = ord("A") if envelope[-5] != ord("A") else ord("B")  # adultera o texto cifrado
        sock.sendall(struct.pack(">I", len(envelope)) + bytes(envelope))
        verificar("pacote adulterado é rejeitado (conexão encerrada)", encerrada_pelo_servidor(sock))
        sock.close()

        chave_errada = Cripto(os.urandom(32))
        sock = socket.create_connection(("127.0.0.1", 6667), timeout=5)
        try:
            canal = CanalSeguro(sock, chave_errada)
            canal.enviar(pacote("hello", cliente="python", usuario={"nick": "Hacker"}))
            canal.receber()
            rejeitado = False
        except (ConnectionError, ErroSeguranca, OSError):
            rejeitado = True
        verificar("cliente com chave errada não é atendido", rejeitado)
        sock.close()

        # Replay: um quadro válido repetido na mesma conexão (mesmo contador) é recusado.
        sock = socket.create_connection(("127.0.0.1", 6667), timeout=5)
        canal = CanalSeguro(sock, cripto)
        canal.enviar(pacote("hello", cliente="python", senha=SENHA, usuario={"nick": f"Replay{SUFIXO}"}))
        canal.receber()  # welcome
        repetido = cripto.cifrar(json.dumps(pacote("ping")), canal._prefixo_envio + "0").encode()
        sock.sendall(struct.pack(">I", len(repetido)) + repetido)
        verificar("quadro repetido (replay) encerra a conexão", encerrada_pelo_servidor(sock))
        sock.close()

        # Handshake gravado de outra conexão: o nonce do servidor é novo, então não confere.
        sock = socket.create_connection(("127.0.0.1", 6667), timeout=5)
        (tamanho,) = struct.unpack(">I", sock.recv(4))
        sock.recv(tamanho)
        antigo = cripto.cifrar(json.dumps({"op": "nonce", "nonce": "AAAAAAAAAAAAAAAAAAAAAA=="}),
                               "chat|hs2|nonce-de-uma-conexao-antiga").encode()
        sock.sendall(struct.pack(">I", len(antigo)) + antigo)
        verificar("handshake reaproveitado de outra conexão é recusado", encerrada_pelo_servidor(sock))
        sock.close()

        print("== Autenticação e identidade")
        respostas: "queue.Queue[dict]" = queue.Queue()
        intruso = ConexaoChat(config.lista("middleware.terceiros"), cripto,
                              lambda: pacote("hello", cliente="python", senha="errada!",
                                             usuario={"nick": ana.nick, "avatar": "homem.png", "cor": "#1f7aec"}),
                              respostas.put, lambda *a: None)
        intruso.iniciar()
        try:
            resposta = respostas.get(timeout=8)
        except queue.Empty:
            resposta = {}
        verificar("senha errada é recusada (sem histórico privado)",
                  resposta.get("op") == "error" and resposta.get("codigo") == "senha-incorreta", str(resposta.get("op")))
        intruso.fechar()
        variante = Cliente(ana.nick.lower(), "python", cripto, config)
        variante.conexao.iniciar()
        boas_vindas = variante.esperar("welcome")
        verificar("nick com outra grafia entra como o cadastrado (canônico)",
                  bool(boas_vindas and boas_vindas.get("voce") == ana.nick), str(boas_vindas and boas_vindas.get("voce")))
        variante.conexao.fechar()
        m_inv = Mensagem(de=ana.nick, para=f"Ninguem{SUFIXO}", texto="para quem?")
        ana.conexao.enviar_mensagem(m_inv)
        ack = ana.esperar("ack", lambda p: p.get("id") == m_inv.id)
        verificar("destinatário inexistente: erro definitivo (não reenvia)",
                  bool(ack and not ack.get("ok") and ack.get("definitivo")), str(ack))

        print("== Publicidade multicast")
        avisos: "queue.Queue[dict]" = queue.Queue()
        receptor = ReceptorPublicidade(config, cripto, avisos.put)
        receptor.iniciar()
        try:
            aviso = avisos.get(timeout=15)
            verificar("aviso multicast cifrado recebido", aviso.get("op") == "ad",
                      f"#{aviso.get('seq')} {aviso.get('arquivo')} emitido por {aviso.get('emissor')}")
            verificar("principal A é quem anuncia", aviso.get("emissor") == "A")
        except queue.Empty:
            verificar("aviso multicast cifrado recebido", False, "nenhum aviso em 15 s (multicast bloqueado?)")

        print("== Coletor de logs")
        origem = f"teste_integracao:{SUFIXO}"
        registrar_erro(config, cripto, origem, RuntimeError("erro de teste"))
        log = RAIZ / "dados" / "logs-a" / "client_python_errors.log"
        verificar("erro de cliente gravado pelo coletor",
                  aguardar(lambda: log.exists() and origem in log.read_text(encoding="utf-8"), 6), str(log))

        print("== Failover: derrubando o middleware A")
        processos["A"].send_signal(signal.SIGKILL)
        processos["A"].wait()
        verificar("clientes migram automaticamente para B",
                  aguardar(lambda: all(c.servidor == "B" and c.conexao.conectado for c in clientes), 25),
                  ", ".join(f"{c.nick}->{c.servidor}" for c in clientes))
        m4 = Mensagem(de=bia.nick, texto="continuando pelo reserva")
        bia.conexao.enviar_mensagem(m4)
        ack = bia.esperar("ack", lambda p: p.get("id") == m4.id)
        verificar("B confirma mensagem após failover", bool(ack and ack.get("ok") and ack.get("servidor") == "B"))
        verificar("cliente Python recebe via B", ana.esperar("message", lambda p: p["msg"]["id"] == m4.id) is not None)
        verificar("mensagem gravada no banco B", contar("b", m4.id) == 1)
        verificar("fica pendente de replicação enquanto A está fora",
                  int(sql("b", f"SELECT COUNT(*) FROM replicacao_pendente WHERE mensagem_id='{m4.id}'")) == 1)

        print("== Retorno do A: convergência dos bancos")
        processos["A"] = iniciar_middleware("A")
        verificar("pendência de B replicada para o banco A", aguardar(lambda: contar("a", m4.id) == 1, 15))
        verificar("outbox de B esvaziada",
                  aguardar(lambda: sql("b", f"SELECT COUNT(*) FROM replicacao_pendente WHERE mensagem_id='{m4.id}'") == "0", 10))
        verificar("histórico de A tem as mensagens anteriores ao failover", contar("a", m1.id) == 1)
    finally:
        for c in clientes:
            c.conexao.fechar()
        for p in processos.values():
            if p.poll() is None:
                p.send_signal(signal.SIGTERM)
                try:
                    p.wait(10)
                except subprocess.TimeoutExpired:
                    p.kill()

    falhas = [r for r in RESULTADOS if not r[1]]
    print(f"\nResultado: {len(RESULTADOS) - len(falhas)}/{len(RESULTADOS)} verificações passaram")
    return 1 if falhas else 0


if __name__ == "__main__":
    sys.exit(main())
