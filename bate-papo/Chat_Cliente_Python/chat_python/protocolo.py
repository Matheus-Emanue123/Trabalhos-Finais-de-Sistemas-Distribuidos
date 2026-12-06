"""Protocolo do bate-papo em Python, compatível byte a byte com o módulo Java chat.comum.

* Serialização: JSON UTF-8 ({"op": ..., "v": 1, ...}).
* Criptografia: AES-256-GCM (biblioteca ``cryptography``), IV aleatório de 12 bytes,
  tag de 128 bits, AAD = "chat-sd|v1|<canal>|<kid>". Envelope:
  {"v":1,"kid":"k1","iv":"<base64>","ct":"<base64 cifra+tag>"}.
* Enquadramento TCP: 4 bytes big-endian com o tamanho + envelope em UTF-8.
"""
from __future__ import annotations

import base64
import json
import os
import socket
import struct
import threading
import time
import uuid
from dataclasses import asdict, dataclass, field

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from .configuracao import Configuracao

CANAL_CHAT = "chat"
CANAL_PUBLICIDADE = "publicidade"
CANAL_LOGS = "logs"
TAMANHO_MAXIMO = 4 * 1024 * 1024
SALA_GERAL = "*"


class ErroSeguranca(Exception):
    """Envelope adulterado, chave diferente ou canal errado (tag GCM inválida)."""


class Cripto:
    def __init__(self, chave: bytes, kid: str = "k1"):
        if len(chave) != 32:
            raise ValueError("A chave AES deve ter 256 bits (32 bytes)")
        self._aes = AESGCM(chave)
        self.kid = kid

    @classmethod
    def de_configuracao(cls, config: Configuracao) -> "Cripto":
        arquivo = config.caminho("chave.arquivo", "config/chave.aes")
        base = config.texto("chave.base64") or arquivo.read_text(encoding="ascii")
        return cls(base64.b64decode(base.strip()), config.texto("chave.id", "k1"))

    @staticmethod
    def _aad(canal: str, kid: str) -> bytes:
        return f"chat-sd|v1|{canal}|{kid}".encode()

    def cifrar(self, texto_claro: str, canal: str) -> str:
        iv = os.urandom(12)
        cifrado = self._aes.encrypt(iv, texto_claro.encode("utf-8"), self._aad(canal, self.kid))
        return json.dumps({"v": 1, "kid": self.kid, "iv": base64.b64encode(iv).decode(),
                           "ct": base64.b64encode(cifrado).decode()}, separators=(",", ":"))

    def decifrar(self, envelope_json: str, canal: str) -> str:
        try:
            envelope = json.loads(envelope_json)
            if envelope.get("v") != 1:
                raise ErroSeguranca("Versão de envelope não suportada")
            if envelope.get("kid") != self.kid:
                raise ErroSeguranca(f"Chave desconhecida: {envelope.get('kid')}")
            iv = base64.b64decode(envelope["iv"])
            cifrado = base64.b64decode(envelope["ct"])
            return self._aes.decrypt(iv, cifrado, self._aad(canal, self.kid)).decode("utf-8")
        except InvalidTag as erro:
            raise ErroSeguranca("Tag GCM inválida: pacote adulterado ou chave errada") from erro
        except (KeyError, ValueError, TypeError) as erro:
            raise ErroSeguranca(f"Envelope inválido: {erro}") from erro


class CanalSeguro:
    """Socket TCP com quadros [tamanho][envelope AES-GCM]; envio thread-safe.

    Igual a chat.comum.CanalSeguro: ao abrir, troca nonces de 128 bits com o servidor e
    autentica cada quadro com canal|nonceServidor.nonceCliente|sentido|contador (anti-replay,
    anti-reflexão e detecção de quadros descartados/reordenados).
    """

    def __init__(self, sock: socket.socket, cripto: Cripto, canal: str = CANAL_CHAT, servidor: bool = False):
        self.sock = sock
        self.cripto = cripto
        self._trava_envio = threading.Lock()
        self._envio = 0
        self._recebimento = 0
        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        if servidor:
            nonce_s = _novo_nonce()
            self._escrever(cripto.cifrar(json.dumps({"op": "nonce", "nonce": nonce_s}), f"{canal}|hs1"))
            nonce_c = _ler_nonce(cripto.decifrar(self._ler(), f"{canal}|hs2|{nonce_s}"))
        else:
            nonce_s = _ler_nonce(cripto.decifrar(self._ler(), f"{canal}|hs1"))
            nonce_c = _novo_nonce()
            self._escrever(cripto.cifrar(json.dumps({"op": "nonce", "nonce": nonce_c}), f"{canal}|hs2|{nonce_s}"))
        sessao = f"{canal}|{nonce_s}.{nonce_c}|"
        self._prefixo_envio = sessao + ("s>c|" if servidor else "c>s|")
        self._prefixo_recebimento = sessao + ("c>s|" if servidor else "s>c|")

    def enviar(self, pacote: dict) -> None:
        texto = json.dumps(pacote, ensure_ascii=False, separators=(",", ":"))
        with self._trava_envio:  # cifrar dentro da trava: ordem dos contadores = ordem no fio
            self._escrever(self.cripto.cifrar(texto, self._prefixo_envio + str(self._envio)))
            self._envio += 1

    def _escrever(self, envelope: str) -> None:
        dados = envelope.encode()
        self.sock.sendall(struct.pack(">I", len(dados)) + dados)

    def _ler_exato(self, n: int) -> bytes:
        partes = bytearray()
        while len(partes) < n:
            bloco = self.sock.recv(n - len(partes))
            if not bloco:
                raise ConnectionError("Conexão encerrada pelo middleware")
            partes.extend(bloco)
        return bytes(partes)

    def _ler(self) -> str:
        (tamanho,) = struct.unpack(">I", self._ler_exato(4))
        if tamanho <= 0 or tamanho > TAMANHO_MAXIMO:
            raise ConnectionError(f"Quadro com tamanho inválido: {tamanho}")
        return self._ler_exato(tamanho).decode("utf-8")

    def receber(self) -> dict:
        envelope = self._ler()
        contador = self._recebimento
        self._recebimento += 1
        return json.loads(self.cripto.decifrar(envelope, self._prefixo_recebimento + str(contador)))

    def fechar(self) -> None:
        try:
            self.sock.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        self.sock.close()


def _novo_nonce() -> str:
    return base64.b64encode(os.urandom(16)).decode()


def _ler_nonce(texto: str) -> str:
    try:
        valor = json.loads(texto)["nonce"]
        if len(base64.b64decode(valor)) != 16:
            raise ValueError("tamanho")
        return valor
    except (KeyError, ValueError, TypeError) as erro:
        raise ErroSeguranca(f"Handshake inválido: {erro}") from erro


def pacote(op: str, **campos) -> dict:
    return {"op": op, "v": 1, **campos}


@dataclass
class Mensagem:
    """Mesmos campos de chat.comum.MensagemChat (Java)."""
    de: str
    para: str = SALA_GERAL
    texto: str = ""
    estilo: str = "fala"
    figurinha: str | None = None
    tipo: str = "texto"
    cliente: str = "python"
    id: str = field(default_factory=lambda: str(uuid.uuid4()))
    servidor: str | None = None
    enviadoEm: int = field(default_factory=lambda: int(time.time() * 1000))
    criadoEm: int = 0
    # Só nas minhas mensagens do histórico: "enviada" | "entregue" | "lida" (calculado pelo middleware).
    estado: str | None = None

    def __post_init__(self):
        if self.figurinha and not self.texto.strip():
            self.tipo = "figurinha"

    def para_json(self) -> dict:
        dados = asdict(self)
        dados.pop("estado", None)  # nunca enviado: o middleware calcula pelos recibos
        return dados

    @classmethod
    def de_json(cls, dados: dict) -> "Mensagem":
        campos = {k: dados.get(k) for k in cls.__dataclass_fields__ if k in dados}
        m = cls(**campos)
        m.para = m.para or SALA_GERAL
        m.texto = m.texto or ""
        m.criadoEm = m.criadoEm or 0
        return m

    def conversa_para(self, eu: str) -> str:
        if self.para == SALA_GERAL:
            return SALA_GERAL
        return self.para if self.de == eu else self.de
