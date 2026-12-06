"""Receptor de publicidade por multicast UDP (IP_ADD_MEMBERSHIP) + busca da imagem por HTTP."""
from __future__ import annotations

import json
import socket
import struct
from collections import OrderedDict
import threading
import time
import urllib.request
from typing import Callable

from .configuracao import Configuracao
from .protocolo import CANAL_PUBLICIDADE, Cripto, ErroSeguranca


def _ip_da_interface(nome: str | None) -> str:
    """Aceita IP direto; para nome de interface (Linux) usa ioctl SIOCGIFADDR."""
    if not nome:
        return "0.0.0.0"
    try:
        socket.inet_aton(nome)
        return nome
    except OSError:
        pass
    try:
        import fcntl
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        return socket.inet_ntoa(fcntl.ioctl(s.fileno(), 0x8915, struct.pack("256s", nome[:15].encode()))[20:24])
    except (OSError, ImportError):
        return "0.0.0.0"


JANELA_MS = 120_000  # tolerância de relógio entre hosts (use NTP)


class ReceptorPublicidade:
    def __init__(self, config: Configuracao, cripto: Cripto, ao_receber: Callable[[dict], None]):
        self.config = config
        self.cripto = cripto
        self.ao_receber = ao_receber
        self._fechado = threading.Event()
        self._vistos: OrderedDict[str, bool] = OrderedDict()

    def iniciar(self) -> None:
        threading.Thread(target=self._executar, name="receptor-multicast", daemon=True).start()

    def _executar(self) -> None:
        grupo = self.config.texto("multicast.grupo", "239.255.10.10")
        porta = self.config.inteiro("multicast.porta", 6670)
        interface = _ip_da_interface(self.config.texto("multicast.interface"))
        while not self._fechado.is_set():
            try:
                sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
                sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                if hasattr(socket, "SO_REUSEPORT"):
                    try:
                        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
                    except OSError:
                        pass
                sock.bind(("", porta))
                # Inscrição no grupo: o kernel passa a entregar os datagramas enviados a ele.
                sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP,
                                socket.inet_aton(grupo) + socket.inet_aton(interface))
                sock.settimeout(30)
                while not self._fechado.is_set():
                    try:
                        dados, remetente = sock.recvfrom(8192)
                    except socket.timeout:
                        continue
                    try:
                        aviso = json.loads(self.cripto.decifrar(dados.decode("utf-8"), CANAL_PUBLICIDADE))
                    except (ErroSeguranca, ValueError):
                        continue
                    chave = f"{aviso.get('emissor')}|{aviso.get('seq')}|{aviso.get('arquivo')}|{aviso.get('emitidoEm')}"
                    idade = abs(time.time() * 1000 - (aviso.get("emitidoEm") or 0))
                    # Anti-replay: descarta avisos antigos (reinjetados) e repetidos.
                    if aviso.get("op") == "ad" and idade <= JANELA_MS and chave not in self._vistos:
                        self._vistos[chave] = True
                        while len(self._vistos) > 256:
                            self._vistos.popitem(last=False)
                        aviso["origemIp"] = remetente[0]
                        self.ao_receber(aviso)
            except OSError as erro:
                print(f"Receptor multicast indisponível ({erro}); nova tentativa em 5 s")
                self._fechado.wait(5)

    def fechar(self) -> None:
        self._fechado.set()


def baixar(url: str, tempo_limite: float = 4.0) -> bytes:
    with urllib.request.urlopen(url, timeout=tempo_limite) as resposta:
        return resposta.read()
