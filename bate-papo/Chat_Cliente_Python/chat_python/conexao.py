"""Conexão persistente com failover automático A → B (equivalente a chat.comum.ConexaoChat).

* Percorre a lista de middlewares sempre a partir do principal.
* Detecta queda por EOF/erro de socket ou falta de resposta ao ping (timeout de 15 s).
* Mensagens ficam pendentes até o "ack"; confirmadas mas não replicadas no par ficam em
  ``_nao_replicadas`` até "replicated". As duas filas são reenviadas (mesmo UUID) ao reconectar.
* Recibos ("entregue"/"lida") sem conexão ficam em ``_recibos_pendentes`` e saem após o welcome.
* Erros definitivos (ack com definitivo=true, senha incorreta) não são repetidos.
Os callbacks são chamados na thread de rede; a interface os repassa para a thread do Qt.
"""
from __future__ import annotations

import socket
import threading
import time
from collections import OrderedDict
from typing import Callable

from .protocolo import CANAL_CHAT, CanalSeguro, Cripto, ErroSeguranca, Mensagem, pacote

CONECTANDO, CONECTADO, DESCONECTADO, ENCERRADO = "CONECTANDO", "CONECTADO", "DESCONECTADO", "ENCERRADO"
ERROS_FATAIS = {"senha-incorreta", "senha-curta", "nick-invalido", "muitas-tentativas"}
MAXIMO_NAO_REPLICADAS = 5000
LOTE_RECIBOS = 500
ORDEM_RECIBO = {"entregue": 1, "lida": 2}


class ConexaoChat:
    def __init__(self, enderecos: list[str], cripto: Cripto, hello: Callable[[], dict],
                 ao_receber: Callable[[dict], None],
                 ao_mudar_estado: Callable[[str, str | None, str | None, str], None]):
        if not enderecos:
            raise ValueError("Nenhum middleware configurado")
        self.enderecos = enderecos
        self.cripto = cripto
        self.hello = hello
        self.ao_receber = ao_receber
        self.ao_mudar_estado = ao_mudar_estado
        self._pendentes: OrderedDict[str, dict] = OrderedDict()
        self._nao_replicadas: OrderedDict[str, dict] = OrderedDict()
        self._replicadas_antes: set[str] = set()
        self._recibos_pendentes: OrderedDict[str, str] = OrderedDict()
        self._trava = threading.Lock()
        self._canal: CanalSeguro | None = None
        self._fechado = threading.Event()
        self.servidor_atual: str | None = None

    def iniciar(self) -> None:
        threading.Thread(target=self._executar, name="conexao-middleware", daemon=True).start()
        threading.Thread(target=self._pingar, name="ping-middleware", daemon=True).start()

    @property
    def conectado(self) -> bool:
        return self._canal is not None

    def enviar(self, dados: dict) -> bool:
        canal = self._canal
        if canal is None:
            return False
        try:
            canal.enviar(dados)
            return True
        except OSError:
            canal.fechar()  # o laço de leitura percebe e faz o failover
            return False

    def enviar_mensagem(self, mensagem: Mensagem) -> None:
        dados = pacote("send", msg=mensagem.para_json())
        with self._trava:
            self._pendentes[mensagem.id] = dados
        self.enviar(dados)

    def enviar_recibos(self, ids: list[str], estado: str) -> None:
        """Recibo do destinatário ("entregue" ou "lida"); sem conexão, guarda para enviar ao reconectar."""
        if not ids or estado not in ORDEM_RECIBO:
            return
        for i in range(0, len(ids), LOTE_RECIBOS):
            lote = ids[i:i + LOTE_RECIBOS]
            if not self.enviar(pacote("receipt", ids=lote, estado=estado)):
                with self._trava:
                    for ident in lote:
                        if ORDEM_RECIBO[estado] > ORDEM_RECIBO.get(self._recibos_pendentes.get(ident), 0):
                            self._recibos_pendentes[ident] = estado

    def _executar(self) -> None:
        while not self._fechado.is_set():
            for endereco in self.enderecos:
                if self._fechado.is_set():
                    break
                if self._conectar_e_atender(endereco):
                    break  # após uma queda, recomeça pelo principal
            self._fechado.wait(1.5)
        self.ao_mudar_estado(ENCERRADO, None, None, "Conexão encerrada")

    def _conectar_e_atender(self, endereco: str) -> bool:
        self.ao_mudar_estado(CONECTANDO, None, endereco, f"Tentando {endereco}")
        host, porta = endereco.rsplit(":", 1)
        conectou = False
        sock = None
        try:
            sock = socket.create_connection((host, int(porta)), timeout=2.5)
            sock.settimeout(15)
            canal = CanalSeguro(sock, self.cripto, CANAL_CHAT)
            canal.enviar(self.hello())
            boas_vindas = canal.receber()
            if boas_vindas.get("op") == "error" and boas_vindas.get("codigo") in ERROS_FATAIS:
                self._fechado.set()  # credenciais recusadas: não adianta tentar o reserva
                self.ao_receber(boas_vindas)
                return False
            if boas_vindas.get("op") != "welcome":
                raise ConnectionError(boas_vindas.get("texto") or f"Resposta inesperada: {boas_vindas.get('op')}")
            self.servidor_atual = boas_vindas.get("servidor", "?")
            self._canal = canal
            conectou = True
            self.ao_mudar_estado(CONECTADO, self.servidor_atual, endereco,
                                 f"Conectado ao middleware {self.servidor_atual} ({endereco})")
            self.ao_receber(boas_vindas)
            with self._trava:
                reenviar = list(self._nao_replicadas.values()) + list(self._pendentes.values())
                por_estado: dict[str, list[str]] = {}
                for ident, estado in self._recibos_pendentes.items():
                    por_estado.setdefault(estado, []).append(ident)
                self._recibos_pendentes.clear()
            for estado, ids in por_estado.items():
                for i in range(0, len(ids), LOTE_RECIBOS):
                    reenviar.append(pacote("receipt", ids=ids[i:i + LOTE_RECIBOS], estado=estado))
            for dados in reenviar:
                canal.enviar(dados)
            while not self._fechado.is_set():
                recebido = canal.receber()
                self._registrar_confirmacao(recebido)
                self.ao_receber(recebido)
        except (OSError, ConnectionError, ErroSeguranca, ValueError) as erro:
            if conectou and not self._fechado.is_set():
                self.ao_mudar_estado(DESCONECTADO, self.servidor_atual, endereco,
                                     f"Conexão com o middleware {self.servidor_atual} perdida: {erro}")
        finally:
            self._canal = None
            if sock is not None:
                sock.close()
        return conectou

    def _registrar_confirmacao(self, dados: dict) -> None:
        op, ident = dados.get("op"), dados.get("id")
        with self._trava:
            if op == "ack" and (dados.get("ok") or dados.get("definitivo")):
                enviado = self._pendentes.pop(ident, None)
                ja_replicada = ident in self._replicadas_antes
                self._replicadas_antes.discard(ident)
                if dados.get("ok") and not dados.get("replicado") and enviado is not None and not ja_replicada:
                    self._nao_replicadas[ident] = enviado
                    while len(self._nao_replicadas) > MAXIMO_NAO_REPLICADAS:
                        self._nao_replicadas.popitem(last=False)
                else:
                    self._nao_replicadas.pop(ident, None)
            elif op == "replicated":
                if self._nao_replicadas.pop(ident, None) is None and ident in self._pendentes:
                    self._replicadas_antes.add(ident)  # "replicated" chegou antes do ack

    def _pingar(self) -> None:
        while not self._fechado.wait(5):
            if self._canal is not None:
                self.enviar(pacote("ping"))

    def fechar(self) -> None:
        self._fechado.set()
        canal = self._canal
        if canal is not None:
            try:
                canal.enviar(pacote("bye"))
            except OSError:
                pass
            canal.fechar()


def aguardar(condicao: Callable[[], bool], segundos: float) -> bool:
    limite = time.time() + segundos
    while time.time() < limite:
        if condicao():
            return True
        time.sleep(0.05)
    return condicao()
