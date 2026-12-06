"""Avatares/figurinhas buscados por HTTP no servidor web central, com cache e cópia local de reserva."""
from __future__ import annotations

import threading
import urllib.request
from pathlib import Path

from PySide6.QtCore import QObject, QRectF, Qt, Signal
from PySide6.QtGui import QColor, QFont, QPainter, QPainterPath, QPixmap

from .configuracao import RAIZ

LOCAIS = [RAIZ / "Chat_Cliente_Desktop" / "src" / "images", RAIZ / "Chat_Cliente_Web" / "src" / "main" / "webapp" / "images"]


class Imagens(QObject):
    carregada = Signal(str)

    def __init__(self, web_base: str):
        super().__init__()
        self.web_base = web_base.rstrip("/")
        self._cache: dict[str, QPixmap] = {}
        self._bytes: dict[str, bytes] = {}
        self._carregando: set[str] = set()
        self._trava = threading.Lock()
        self.carregada.connect(self._converter)

    def obter(self, arquivo: str) -> QPixmap | None:
        if arquivo in self._cache:
            return self._cache[arquivo]
        with self._trava:
            if arquivo in self._carregando:
                return None
            self._carregando.add(arquivo)
        threading.Thread(target=self._baixar, args=(arquivo,), daemon=True).start()
        return None

    def _baixar(self, arquivo: str) -> None:
        dados = None
        try:
            with urllib.request.urlopen(f"{self.web_base}/figurinhas/{arquivo}", timeout=4) as r:
                dados = r.read()
        except OSError:
            for pasta in LOCAIS:
                local = Path(pasta) / arquivo
                if local.is_file():
                    dados = local.read_bytes()
                    break
        if dados:
            self._bytes[arquivo] = dados
            self.carregada.emit(arquivo)  # QPixmap só pode ser criado na thread da interface
        else:
            # Sem servidor web e sem cópia local: libera nova tentativa daqui a 10 s.
            threading.Timer(10, lambda: self._carregando.discard(arquivo)).start()

    def _converter(self, arquivo: str) -> None:
        pixmap = QPixmap()
        pixmap.loadFromData(self._bytes.pop(arquivo, b""))
        if not pixmap.isNull():
            self._cache[arquivo] = pixmap


def circular(pixmap: QPixmap | None, tamanho: int, nome: str = "?", cor: str = "#dfe5e7") -> QPixmap:
    """Avatar redondo; sem imagem, desenha a inicial sobre a cor do usuário."""
    escala = 2
    resultado = QPixmap(tamanho * escala, tamanho * escala)
    resultado.setDevicePixelRatio(escala)
    resultado.fill(Qt.transparent)
    p = QPainter(resultado)
    p.setRenderHint(QPainter.Antialiasing)
    p.setRenderHint(QPainter.SmoothPixmapTransform)
    caminho = QPainterPath()
    caminho.addEllipse(QRectF(0, 0, tamanho, tamanho))
    p.setClipPath(caminho)
    if pixmap is not None:
        p.fillRect(QRectF(0, 0, tamanho, tamanho), QColor("#dfe5e7"))
        margem = tamanho / 8
        alvo = QRectF(margem, margem, tamanho - 2 * margem, tamanho - 2 * margem)
        p.drawPixmap(alvo, pixmap, QRectF(pixmap.rect()))
    else:
        p.fillRect(QRectF(0, 0, tamanho, tamanho), QColor(cor))
        p.setPen(QColor("white"))
        fonte = QFont()
        fonte.setBold(True)
        fonte.setPixelSize(int(tamanho * 0.42))
        p.setFont(fonte)
        p.drawText(QRectF(0, 0, tamanho, tamanho), Qt.AlignCenter, (nome or "?")[:1].upper())
    p.end()
    return resultado


def icone_grupo(tamanho: int) -> QPixmap:
    escala = 2
    resultado = QPixmap(tamanho * escala, tamanho * escala)
    resultado.setDevicePixelRatio(escala)
    resultado.fill(Qt.transparent)
    p = QPainter(resultado)
    p.setRenderHint(QPainter.Antialiasing)
    p.setBrush(QColor("#dfe5e7"))
    p.setPen(Qt.NoPen)
    p.drawEllipse(QRectF(0, 0, tamanho, tamanho))
    p.setBrush(QColor("white"))
    t = tamanho
    p.drawEllipse(QRectF(t * 0.24, t * 0.22, t * 0.24, t * 0.24))
    p.drawEllipse(QRectF(t * 0.52, t * 0.22, t * 0.24, t * 0.24))
    p.drawChord(QRectF(t * 0.12, t * 0.5, t * 0.4, t * 0.5), 0, 180 * 16)
    p.drawChord(QRectF(t * 0.48, t * 0.5, t * 0.4, t * 0.5), 0, 180 * 16)
    p.end()
    return resultado
