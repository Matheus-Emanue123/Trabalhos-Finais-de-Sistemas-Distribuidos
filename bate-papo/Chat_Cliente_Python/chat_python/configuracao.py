"""Leitura do mesmo config/chat.properties usado pelos clientes Java.

Prioridade: variáveis de ambiente CHAT_<CHAVE> (ex.: CHAT_MIDDLEWARE_TERCEIROS) >
arquivo indicado por CHAT_CONFIG > config/chat.properties do repositório.
"""
from __future__ import annotations

import os
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]


def _ler_properties(caminho: Path) -> dict[str, str]:
    valores: dict[str, str] = {}
    for linha in caminho.read_text(encoding="utf-8").splitlines():
        linha = linha.strip()
        if not linha or linha.startswith(("#", "!")) or "=" not in linha:
            continue
        chave, valor = linha.split("=", 1)
        valores[chave.strip()] = valor.strip()
    incluir = valores.get("incluir")
    if incluir:
        base = _ler_properties(caminho.parent / incluir)
        base.update(valores)
        valores = base
    return valores


class Configuracao:
    def __init__(self, arquivo: str | os.PathLike | None = None):
        caminho = Path(arquivo or os.environ.get("CHAT_CONFIG", RAIZ / "config" / "chat.properties"))
        self.origem = caminho.resolve()
        self.valores = _ler_properties(caminho) if caminho.is_file() else {}

    def texto(self, chave: str, padrao: str | None = None) -> str | None:
        ambiente = os.environ.get("CHAT_" + chave.upper().replace(".", "_"))
        if ambiente:
            return ambiente.strip()
        valor = self.valores.get(chave)
        return valor if valor else padrao

    def inteiro(self, chave: str, padrao: int) -> int:
        valor = self.texto(chave)
        return int(valor) if valor else padrao

    def lista(self, chave: str, padrao: str = "") -> list[str]:
        return [item.strip() for item in (self.texto(chave, padrao) or "").split(",") if item.strip()]

    def caminho(self, chave: str, padrao: str) -> Path:
        valor = Path(self.texto(chave, padrao))
        return valor if valor.is_absolute() else RAIZ / valor
