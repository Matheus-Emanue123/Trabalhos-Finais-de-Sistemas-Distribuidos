"""Envio de exceções capturadas ao coletor de logs do middleware (corpo cifrado com AES-GCM)."""
from __future__ import annotations

import json
import socket
import threading
import traceback
import urllib.request

from .configuracao import Configuracao
from .protocolo import CANAL_LOGS, Cripto


def registrar_erro(config: Configuracao, cripto: Cripto, origem: str, erro: BaseException) -> None:
    def enviar():
        corpo = json.dumps({"op": "error-report", "v": 1, "tipo": "python", "computador": socket.gethostname(),
                            "origem": origem, "mensagem": f"{type(erro).__name__}: {erro}"}, ensure_ascii=False)
        envelope = cripto.cifrar(corpo, CANAL_LOGS).encode()
        for coletor in config.lista("logs.enderecos", "127.0.0.1:6664,127.0.0.1:7664"):
            try:
                requisicao = urllib.request.Request(f"http://{coletor}/errors", data=envelope, method="POST",
                                                    headers={"Content-Type": "application/json"})
                with urllib.request.urlopen(requisicao, timeout=3):
                    return
            except OSError:
                continue
        print("Coletor indisponível; erro local:\n" + "".join(traceback.format_exception(erro)))

    threading.Thread(target=enviar, daemon=True).start()
