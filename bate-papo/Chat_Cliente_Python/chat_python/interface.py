"""Interface gráfica do cliente Python (PySide6/Qt), no estilo dos mensageiros populares.

Threads de rede (ConexaoChat, ReceptorPublicidade) nunca tocam widgets: elas emitem sinais
Qt (Ponte), que o Qt entrega na thread da interface (conexão enfileirada).
"""
from __future__ import annotations

import os
import socket
import sys
import threading
import time
from datetime import date, datetime, timedelta

from PySide6.QtCore import QBuffer, QByteArray, QEvent, QIODevice, QObject, QSize, Qt, QTimer, Signal
from PySide6.QtGui import QColor, QFont, QFontDatabase, QIcon, QImage, QMovie, QPainter, QPixmap
from PySide6.QtWidgets import (QApplication, QButtonGroup, QComboBox, QFrame, QGridLayout, QHBoxLayout, QLabel,
                               QLineEdit, QListWidget, QListWidgetItem, QMainWindow, QMenu, QMessageBox, QPlainTextEdit,
                               QPushButton, QScrollArea, QSizePolicy, QSplitter, QTabWidget, QToolButton, QVBoxLayout,
                               QWidget)

from .conexao import CONECTADO, CONECTANDO, DESCONECTADO, ConexaoChat
from .configuracao import Configuracao
from .imagens import Imagens, circular, icone_grupo
from .protocolo import SALA_GERAL, Cripto, Mensagem, pacote
from .publicidade import ReceptorPublicidade, baixar
from .telemetria import registrar_erro

# Estados das minhas mensagens (regra do WhatsApp); os confirmados (> 0) nunca regridem.
ORDEM_SITUACAO = {"pendente": 0, "erro": 0, "enviada": 1, "entregue": 2, "lida": 3}

AVATARES = ["homem.png", "menina.png", "manIcon.png", "woman.png", "neutralIcon.png", "sinal-de-interrogacao.png"]
CORES = ["#1f7aec", "#00a884", "#d93a3a", "#8e44ad", "#e67e22", "#111b21"]
EMOJIS = ["😀", "😁", "😂", "🤣", "😊", "😍", "😘", "😎", "🤔", "😮", "😢", "😭", "😡", "👍", "👎", "👏",
          "🙏", "💪", "🎉", "🔥", "❤️", "💔", "👌", "✅"]
FIGURINHAS = ["coracao", "beijo", "dinheiro", "homem", "menina", "sinal-de-interrogacao"]

ESTILO = """
QWidget { font-family: 'Segoe UI', 'Noto Sans', Cantarell, @EMOJI@ sans-serif; font-size: 14px; color: #111b21; }
QMainWindow, #lateral { background: white; }
#topoLateral, #topoConversa, #entrada { background: #f0f2f5; }
#topoConversa { border-left: 1px solid #e9edef; border-bottom: 1px solid #e9edef; }
#busca { background: #f0f2f5; border: none; border-radius: 8px; padding: 8px 14px; }
QListWidget { border: none; outline: none; background: white; }
QListWidget::item { border: none; }
QListWidget::item:selected { background: #f0f2f5; }
QListWidget::item:hover:!selected { background: #f5f6f6; }
#areaMensagens, #areaMensagens > QWidget > QWidget { background: #efeae2; border: none; }
#texto { background: white; border: none; border-radius: 8px; padding: 8px 12px; font-size: 15px; }
#enviar { background: #00a884; border: none; border-radius: 22px; color: white; font-size: 18px; }
#enviar:hover { background: #008069; }
QToolButton#icone { border: none; border-radius: 20px; font-size: 20px; color: #54656f; padding: 4px; }
QToolButton#icone:hover { background: rgba(0,0,0,0.06); }
QToolButton::menu-indicator { image: none; width: 0; }
QComboBox#estilo::drop-down { border: none; width: 16px; }
QComboBox#estilo { background: white; border: 1px solid #e9edef; border-radius: 16px; padding: 6px 10px; color: #008069; font-weight: 600; }
#banner { background: #fff3c4; color: #54656f; padding: 7px 16px; font-size: 13px; }
#banner[reserva="true"] { background: #e7f8f1; }
#chip { background: white; color: #667781; border-radius: 8px; padding: 5px 12px; font-size: 12px; }
#chipAviso { background: #fff3c4; color: #54656f; border-radius: 8px; padding: 5px 12px; font-size: 12px; }
#balaoMeu { background: #d9fdd3; border-radius: 8px; }
#balaoOutro { background: white; border-radius: 8px; }
#balaoFigurinha { background: transparent; }
#publicidade { background: #f0f2f5; border-top: 1px solid #e9edef; }
QScrollBar:vertical { background: transparent; width: 8px; margin: 0; }
QScrollBar::handle:vertical { background: rgba(0,0,0,0.22); border-radius: 4px; min-height: 30px; }
QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical { height: 0; }
QScrollBar::add-page:vertical, QScrollBar::sub-page:vertical { background: transparent; }
#loginFundo { background: #d1d7db; }
#cartao { background: white; }
#loginNick { background: #f0f2f5; border: none; border-radius: 10px; padding: 10px 14px; font-size: 15px; }
#rotulo { color: #008069; font-weight: 700; font-size: 12px; }
#entrar { background: #00a884; color: white; border: none; border-radius: 22px; padding: 12px; font-weight: 600; font-size: 15px; }
#entrar:hover { background: #008069; }
QMenu { background: white; border: 1px solid #e9edef; padding: 6px 0; }
QMenu::item { padding: 9px 22px; }
QMenu::item:selected { background: #f0f2f5; }
"""


def chave(m: Mensagem) -> int:
    return m.criadoEm if m.criadoEm > 0 else m.enviadoEm


def hora(ms: int) -> str:
    return datetime.fromtimestamp(ms / 1000).strftime("%H:%M")


def dia(ms: int) -> date:
    return datetime.fromtimestamp(ms / 1000).date()


def rotulo_dia(d: date) -> str:
    hoje = date.today()
    if d == hoje:
        return "HOJE"
    if d == hoje - timedelta(days=1):
        return "ONTEM"
    return d.strftime("%d/%m/%Y")


def hora_lista(ms: int) -> str:
    if not ms:
        return ""
    d = dia(ms)
    if d == date.today():
        return hora(ms)
    if d == date.today() - timedelta(days=1):
        return "Ontem"
    return d.strftime("%d/%m")


def visto_por_ultimo(ms: int) -> str:
    if not ms:
        return "offline"
    d = dia(ms)
    quando = "hoje" if d == date.today() else "ontem" if d == date.today() - timedelta(days=1) else "em " + d.strftime("%d/%m")
    return f"visto por último {quando} às {hora(ms)}"


ROTULO_CLIENTE = {"web": "Web", "python": "Python", "desktop": "Desktop"}


def converter_emoticons(t: str) -> str:
    for de, para in (("</3", "💔"), ("<3", "❤️"), ("<ok>", "👌"), (":-)", "😁"), (";-)", "😉"), ("-_-", "😑"), ("s2_s2", "😍")):
        t = t.replace(de, para)
    return t


class Ponte(QObject):
    """Sinais emitidos pelas threads de rede e entregues na thread da interface."""
    pacote = Signal(dict)
    estado = Signal(str, object, object, str)
    anuncio = Signal(dict)
    imagem_anuncio = Signal(int, bytes, str)


# =========================================================================== login

class TelaLogin(QWidget):
    entrou = Signal(dict)

    def __init__(self, config: Configuracao, imagens: Imagens):
        super().__init__()
        self.setObjectName("loginFundo")
        self.setWindowTitle("Bate-papo SD · Python")
        self.imagens = imagens
        self.avatar = AVATARES[0]
        self.cor = CORES[0]
        fundo = QVBoxLayout(self)
        fundo.setAlignment(Qt.AlignCenter)
        cartao = QFrame(objectName="cartao")
        cartao.setFixedWidth(520)
        lay = QVBoxLayout(cartao)
        lay.setContentsMargins(44, 32, 44, 26)
        titulo = QLabel("Bate-papo SD")
        titulo.setStyleSheet("font-size: 26px; font-weight: 600;")
        sub = QLabel("Cliente Python (PySide6) conversando com Desktop e Web.\n"
                     "Mensagens em JSON protegidas por AES-256-GCM.")
        sub.setStyleSheet("color: #667781;")
        self.nick = QLineEdit(objectName="loginNick", placeholderText="Seu nickname", maxLength=24)
        self.senha = QLineEdit(objectName="loginNick", maxLength=64,
                               placeholderText="No primeiro acesso, a senha escolhida fica cadastrada")
        self.senha.setEchoMode(QLineEdit.Password)
        self.nick.returnPressed.connect(self.senha.setFocus)
        self.senha.returnPressed.connect(self._entrar)
        lay.addWidget(titulo)
        lay.addWidget(sub)
        lay.addSpacing(16)
        lay.addWidget(QLabel("NICKNAME", objectName="rotulo"))
        lay.addWidget(self.nick)
        lay.addSpacing(6)
        lay.addWidget(QLabel("SENHA", objectName="rotulo"))
        lay.addWidget(self.senha)
        lay.addSpacing(10)
        lay.addWidget(QLabel("AVATAR", objectName="rotulo"))
        linha_av = QHBoxLayout()
        self.grupo_av = QButtonGroup(self)
        self.botoes_av: dict[str, QToolButton] = {}
        for i, a in enumerate(AVATARES):
            b = QToolButton(checkable=True)
            b.setFixedSize(58, 58)
            b.setIconSize(QSize(50, 50))
            b.setStyleSheet("QToolButton{border:3px solid transparent;border-radius:29px;background:transparent}"
                            "QToolButton:checked{border-color:#00a884}")
            b.setChecked(i == 0)
            b.clicked.connect(lambda _=False, a=a: setattr(self, "avatar", a))
            self.grupo_av.addButton(b)
            self.botoes_av[a] = b
            linha_av.addWidget(b)
        linha_av.addStretch()
        lay.addLayout(linha_av)
        lay.addSpacing(10)
        lay.addWidget(QLabel("COR DO SEU NOME", objectName="rotulo"))
        linha_cor = QHBoxLayout()
        grupo_cor = QButtonGroup(self)
        for i, c in enumerate(CORES):
            b = QToolButton(checkable=True)
            b.setFixedSize(40, 40)
            b.setStyleSheet(f"QToolButton{{background:{c};border:4px solid white;border-radius:20px}}"
                            f"QToolButton:checked{{border:4px solid #00a884}}")
            b.setChecked(i == 0)
            b.clicked.connect(lambda _=False, c=c: setattr(self, "cor", c))
            grupo_cor.addButton(b)
            linha_cor.addWidget(b)
        linha_cor.addStretch()
        lay.addLayout(linha_cor)
        self.erro = QLabel("")
        self.erro.setTextFormat(Qt.PlainText)
        self.erro.setWordWrap(True)
        self.erro.setStyleSheet("color: #ea0038;")
        lay.addWidget(self.erro)
        entrar = QPushButton("Entrar na conversa", objectName="entrar")
        entrar.setCursor(Qt.PointingHandCursor)
        entrar.clicked.connect(self._entrar)
        lay.addWidget(entrar)
        rodape = QLabel("Middlewares: " + " → ".join(config.lista("middleware.terceiros")) + " (failover automático)\n"
                        "Servidor web: " + config.texto("web.base", "http://127.0.0.1:8080"))
        rodape.setStyleSheet("color: #667781; font-size: 12px;")
        lay.addSpacing(8)
        lay.addWidget(rodape)
        fundo.addWidget(cartao)
        imagens.carregada.connect(lambda _: QTimer.singleShot(0, self._icones))
        self._icones()
        self.resize(1000, 720)

    def _icones(self):
        for a, b in self.botoes_av.items():
            b.setIcon(QIcon(circular(self.imagens.obter(a), 50)))

    def paintEvent(self, evento):
        p = QPainter(self)
        p.fillRect(self.rect(), QColor("#d1d7db"))
        p.fillRect(0, 0, self.width(), 222, QColor("#008069"))
        p.end()

    def closeEvent(self, evento):
        super().closeEvent(evento)
        QApplication.quit()

    def mostrar_erro(self, texto: str) -> None:
        self.erro.setText(texto)

    def _entrar(self):
        nick = " ".join(self.nick.text().split())
        if not nick or len(nick) > 24 or any(c in nick for c in "*<>&\"'`\\"):
            self.erro.setText("Nickname de 1 a 24 caracteres, sem * < > & aspas ou barra invertida.")
            return
        if len(self.senha.text()) < 4:
            self.erro.setText("A senha precisa de pelo menos 4 caracteres.")
            return
        self.entrou.emit({"nick": nick, "avatar": self.avatar, "cor": self.cor, "senha": self.senha.text()})


# =========================================================================== componentes

class Balao(QWidget):
    """Linha com um balão de mensagem alinhado à direita (minha) ou à esquerda."""

    def __init__(self, janela: "JanelaChat", m: Mensagem, mostrar_nome: bool, inicio: bool):
        super().__init__()
        self.janela = janela
        self.m = m
        minha = m.de == janela.eu["nick"]
        so_figurinha = bool(m.figurinha) and not m.texto
        linha = QHBoxLayout(self)
        linha.setContentsMargins(56 if minha else 28, 8 if inicio else 2, 28 if minha else 56, 0)
        self.caixa = QFrame(objectName="balaoFigurinha" if so_figurinha else ("balaoMeu" if minha else "balaoOutro"))
        self.caixa.setToolTip(f"Enviada pelo cliente {ROTULO_CLIENTE.get(m.cliente, '?')}"
                              + (f" · middleware {m.servidor}" if m.servidor else "") + f"\nid {m.id}")
        corpo = QVBoxLayout(self.caixa)
        corpo.setContentsMargins(9, 6, 9, 6)
        corpo.setSpacing(2)
        if mostrar_nome:
            autor = QLabel(m.de)
            autor.setTextFormat(Qt.PlainText)
            cor = janela.usuarios.get(m.de, {}).get("cor", "#008069")
            autor.setStyleSheet(f"color: {cor}; font-weight: 600; font-size: 13px; background: transparent;")
            corpo.addWidget(autor)
        if m.figurinha:
            fig = QLabel()
            fig.setFixedSize(120, 120)
            fig.setStyleSheet("background: transparent;")
            pix = janela.imagens.obter(m.figurinha + ".png")
            if pix:
                fig.setPixmap(pix.scaled(120, 120, Qt.KeepAspectRatio, Qt.SmoothTransformation))
            else:
                janela.figurinhas_pendentes.append((fig, m.figurinha + ".png"))
            corpo.addWidget(fig, 0, Qt.AlignRight if minha else Qt.AlignLeft)
        if m.texto:
            texto = m.texto
            estilo = "font-size: 14.5px;"
            if m.estilo == "grita":
                texto, estilo = "📢 " + texto.upper(), "font-size: 18px; font-weight: 700;"
            elif m.estilo == "xinga":
                texto, estilo = "🤬 " + texto.upper() + "!!!!!", "font-size: 20px; font-weight: 800; color: #c62828;"
            self.rotulo = QLabel(texto)
            self.rotulo.setWordWrap(True)
            self.rotulo.setTextInteractionFlags(Qt.TextSelectableByMouse)
            self.rotulo.setTextFormat(Qt.PlainText)
            self.rotulo.setStyleSheet(estilo + " background: transparent;")
            corpo.addWidget(self.rotulo)
        self.meta = QLabel()
        self.meta.setStyleSheet("color: #667781; font-size: 11px; background: transparent;"
                                + (" background: rgba(0,0,0,0.35); color: white; border-radius: 7px; padding: 0 5px;" if so_figurinha else ""))
        self.meta.setTextFormat(Qt.RichText)
        self.meta.mousePressEvent = lambda e: self._clicar_meta()
        corpo.addWidget(self.meta, 0, Qt.AlignRight)
        self.atualizar_meta()
        if minha:
            linha.addStretch()
        linha.addWidget(self.caixa)
        if not minha:
            linha.addStretch()
        self.ajustar_largura(janela.area.viewport().width())

    def ajustar_largura(self, largura: int):
        maximo = max(180, int((largura - 84) * 0.78))
        self.caixa.setMaximumWidth(maximo)
        rotulo = getattr(self, "rotulo", None)
        if rotulo is not None:
            # QLabel com quebra de linha escolhe a menor largura possível; fixamos a largura
            # natural do texto (limitada ao máximo) para o balão crescer como nos mensageiros.
            metrica = rotulo.fontMetrics()
            natural = max(metrica.horizontalAdvance(linha) for linha in rotulo.text().split("\n")) + 6
            rotulo.setMinimumWidth(min(natural, maximo - 18))

    def atualizar_meta(self):
        m = self.m
        minha = m.de == self.janela.eu["nick"]
        origem = "" if minha else ROTULO_CLIENTE.get(m.cliente, "?").lower() + " · "
        situacao = self.janela.situacao.get(m.id, "enviada")
        marca = ""
        if minha:
            # 🕓 pendente · ✓ enviada · ✓✓ cinza entregue · ✓✓ azul lida (na sala geral: por todos)
            grupo = m.para == SALA_GERAL
            marca = {"pendente": " <span style='color:#8696a0'>🕓</span>",
                     "enviada": " <span style='color:#8696a0'>✓</span>",
                     "entregue": " <span style='color:#8696a0'>✓✓</span>",
                     "lida": " <span style='color:#53bdeb'>✓✓</span>",
                     "erro": " <span style='color:#ea0038;font-weight:700'>⚠ reenviar</span>"}[situacao]
            self.meta.setToolTip({"pendente": "Aguardando confirmação do middleware",
                                  "enviada": f"Enviada (gravada no middleware {m.servidor or ''})",
                                  "entregue": "Entregue a todos os participantes" if grupo else "Entregue",
                                  "lida": "Lida por todos os participantes" if grupo else "Lida",
                                  "erro": "Não gravada — clique para reenviar"}[situacao])
        self.meta.setText(f"{origem}{hora(chave(m))}{marca}")

    def _clicar_meta(self):
        if self.janela.situacao.get(self.m.id) == "erro":
            self.janela.situacao[self.m.id] = "pendente"
            self.atualizar_meta()
            self.janela.conexao.enviar_mensagem(self.m)


class ItemConversa(QWidget):
    def __init__(self, avatar: QPixmap, titulo: str, previa: str, quando: str, nao_lidas: int, online: bool, digitando: bool):
        super().__init__()
        self.setFixedHeight(72)
        lay = QHBoxLayout(self)
        lay.setContentsMargins(14, 0, 14, 0)
        lay.setSpacing(14)
        foto = QLabel()
        foto.setFixedSize(52, 52)
        if online:
            p = QPainter(avatar)
            p.setRenderHint(QPainter.Antialiasing)
            p.setPen(Qt.NoPen)
            p.setBrush(QColor("white"))
            p.drawEllipse(35, 35, 14, 14)
            p.setBrush(QColor("#25d366"))
            p.drawEllipse(37, 37, 10, 10)
            p.end()
        foto.setPixmap(avatar)
        lay.addWidget(foto)
        coluna = QVBoxLayout()
        coluna.setSpacing(0)
        coluna.setContentsMargins(0, 12, 0, 12)
        l1 = QHBoxLayout()
        nome = QLabel(titulo)
        nome.setTextFormat(Qt.PlainText)
        nome.setStyleSheet("font-size: 16px; background: transparent;")
        h = QLabel(quando)
        h.setStyleSheet(f"font-size: 12px; color: {'#1fa855' if nao_lidas else '#667781'}; background: transparent;")
        l1.addWidget(nome, 1)
        l1.addWidget(h)
        l2 = QHBoxLayout()
        p = QLabel(previa)
        p.setTextFormat(Qt.PlainText)  # a prévia contém texto de mensagens: nunca interpretar como HTML
        p.setStyleSheet(f"font-size: 14px; color: {'#1fa855' if digitando else '#667781'}; background: transparent;")
        p.setMinimumWidth(10)
        p.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Preferred)
        l2.addWidget(p, 1)
        if nao_lidas:
            badge = QLabel("99+" if nao_lidas > 99 else str(nao_lidas))
            badge.setAlignment(Qt.AlignCenter)
            badge.setMinimumSize(20, 20)
            badge.setStyleSheet("background:#25d366;color:white;border-radius:10px;font-size:12px;font-weight:700;padding:0 6px;")
            l2.addWidget(badge)
        coluna.addLayout(l1)
        coluna.addLayout(l2)
        lay.addLayout(coluna, 1)


# =========================================================================== janela principal

class JanelaChat(QMainWindow):
    voltar_ao_login = Signal(str)  # motivo (vazio = "Sair")

    def __init__(self, config: Configuracao, cripto: Cripto, imagens: Imagens, eu: dict):
        super().__init__()
        self.senha = eu.pop("senha", "")
        self.config, self.cripto, self.imagens, self.eu = config, cripto, imagens, eu
        self._motivo_saida: str | None = None
        self.setWindowTitle(f"Bate-papo SD — {eu['nick']} (Python)")
        self.mensagens: dict[str, Mensagem] = {}
        self.situacao: dict[str, str] = {}  # id → pendente | enviada | entregue | lida | erro
        self.lidas_enviadas: set[str] = set()  # recibos "lida" já enviados
        self.usuarios: dict[str, dict] = {eu["nick"]: {**eu, "online": True, "cliente": "python"}}
        self.nao_lidas: dict[str, int] = {}
        self.digitando: dict[str, dict[str, float]] = {}
        self.avisos: list[tuple[int, str]] = []
        self.conversa = SALA_GERAL
        self.servidor = None
        self.baloes: dict[str, Balao] = {}
        self.figurinhas_pendentes: list[tuple[QLabel, str]] = []
        self.ultimo_digitando = 0.0
        self.seq_anuncio = -1
        self.filme_anuncio: QMovie | None = None

        self.ponte = Ponte()
        self.ponte.pacote.connect(self._processar)
        self.ponte.estado.connect(self._mudou_estado)
        self.ponte.anuncio.connect(self._anuncio)
        self.ponte.imagem_anuncio.connect(self._mostrar_anuncio)
        self._montar()
        imagens.carregada.connect(self._ao_carregar_imagem)  # método ligado: desconecta quando a janela morre

        self.conexao = ConexaoChat(config.lista("middleware.terceiros", "127.0.0.1:6667,127.0.0.1:7667"), cripto,
                                   lambda: pacote("hello", cliente="python", senha=self.senha, usuario=self.eu),
                                   self.ponte.pacote.emit, self.ponte.estado.emit)
        self.receptor = ReceptorPublicidade(config, cripto, self.ponte.anuncio.emit)
        self.conexao.iniciar()
        self.receptor.iniciar()
        self.parar_digitando = QTimer(self, singleShot=True, interval=3500)
        self.parar_digitando.timeout.connect(lambda: self._digitar(False))
        relogio = QTimer(self, interval=1000)
        relogio.timeout.connect(self._expirar_digitando)
        relogio.start()
        self._abrir(SALA_GERAL)
        self.resize(1180, 760)

    # ---------------------------------------------------------------- montagem
    def _montar(self):
        divisao = QSplitter()
        divisao.setHandleWidth(1)
        divisao.addWidget(self._montar_lateral())
        divisao.addWidget(self._montar_conversa())
        divisao.setSizes([390, 790])
        self.setCentralWidget(divisao)

    def _montar_lateral(self) -> QWidget:
        lateral = QWidget(objectName="lateral")
        lateral.setMinimumWidth(300)
        lay = QVBoxLayout(lateral)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.setSpacing(0)
        topo = QFrame(objectName="topoLateral")
        topo.setFixedHeight(64)
        t = QHBoxLayout(topo)
        t.setContentsMargins(16, 10, 10, 10)
        self.meu_avatar = QLabel()
        self.meu_avatar.setFixedSize(40, 40)
        identidade = QVBoxLayout()
        identidade.setSpacing(0)
        nome = QLabel(self.eu["nick"])
        nome.setTextFormat(Qt.PlainText)
        self.meu_nome = nome
        nome.setStyleSheet(f"font-weight: 700; font-size: 15px; color: {self.eu['cor']}; background: transparent;")
        self.status = QLabel("● conectando…")
        self.status.setStyleSheet("font-size: 12px; color: #d48806; background: transparent;")
        identidade.addWidget(nome)
        identidade.addWidget(self.status)
        menu = QToolButton(objectName="icone", text="⋮")
        menu.setPopupMode(QToolButton.InstantPopup)
        m = QMenu(menu)
        m.addAction("Detalhes da conexão", self._detalhes)
        m.addAction("Demonstrar erro (telemetria)", self._demonstrar_erro)
        m.addSeparator()
        m.addAction("Sair", lambda: self._sair(""))
        menu.setMenu(m)
        t.addWidget(self.meu_avatar)
        t.addLayout(identidade, 1)
        t.addWidget(menu)
        lay.addWidget(topo)

        caixa_busca = QWidget()
        cb = QHBoxLayout(caixa_busca)
        cb.setContentsMargins(12, 8, 12, 8)
        self.busca = QLineEdit(objectName="busca", placeholderText="Pesquisar ou começar uma nova conversa")
        self.busca.textChanged.connect(self._atualizar_lista)
        cb.addWidget(self.busca)
        lay.addWidget(caixa_busca)

        self.lista = QListWidget()
        self.lista.itemClicked.connect(lambda item: self._abrir(item.data(Qt.UserRole)))
        lay.addWidget(self.lista, 1)

        pub = QFrame(objectName="publicidade")
        p = QVBoxLayout(pub)
        p.setContentsMargins(12, 8, 12, 12)
        p.setSpacing(6)
        self.legenda_pub = QLabel("Aguardando anúncio por multicast…")
        self.legenda_pub.setTextFormat(Qt.PlainText)
        self.legenda_pub.setStyleSheet("color: #667781; font-size: 11px; background: transparent;")
        self.imagem_pub = QLabel()
        self.imagem_pub.setFixedHeight(110)
        self.imagem_pub.setAlignment(Qt.AlignCenter)
        self.imagem_pub.setStyleSheet("background: #e2e6e9; border-radius: 10px;")
        p.addWidget(self.legenda_pub)
        p.addWidget(self.imagem_pub)
        lay.addWidget(pub)
        return lateral

    def _montar_conversa(self) -> QWidget:
        conversa = QWidget()
        lay = QVBoxLayout(conversa)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.setSpacing(0)
        topo = QFrame(objectName="topoConversa")
        topo.setFixedHeight(64)
        t = QHBoxLayout(topo)
        t.setContentsMargins(16, 10, 12, 10)
        self.avatar_conversa = QLabel()
        self.avatar_conversa.setFixedSize(40, 40)
        textos = QVBoxLayout()
        textos.setSpacing(0)
        self.titulo = QLabel("Sala geral")
        self.titulo.setTextFormat(Qt.PlainText)
        self.titulo.setStyleSheet("font-weight: 600; font-size: 16px; background: transparent;")
        self.subtitulo = QLabel("")
        self.subtitulo.setTextFormat(Qt.PlainText)
        self.subtitulo.setStyleSheet("color: #667781; font-size: 13px; background: transparent;")
        textos.addWidget(self.titulo)
        textos.addWidget(self.subtitulo)
        erro = QToolButton(objectName="icone", text="⚠")
        erro.setToolTip("Demonstrar erro (envia exceção ao coletor de logs)")
        erro.clicked.connect(self._demonstrar_erro)
        t.addWidget(self.avatar_conversa)
        t.addSpacing(10)
        t.addLayout(textos, 1)
        t.addWidget(erro)
        lay.addWidget(topo)

        self.banner = QLabel(objectName="banner")
        self.banner.setTextFormat(Qt.PlainText)
        self.banner.setWordWrap(True)
        self.banner.hide()
        lay.addWidget(self.banner)

        self.area = QScrollArea(objectName="areaMensagens")
        self.area.setWidgetResizable(True)
        self.area.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.conteudo = QWidget()
        self.coluna = QVBoxLayout(self.conteudo)
        self.coluna.setContentsMargins(0, 10, 0, 10)
        self.coluna.setSpacing(0)
        self.coluna.addStretch()
        self.area.setWidget(self.conteudo)
        self.area.viewport().installEventFilter(self)
        self.area.verticalScrollBar().rangeChanged.connect(self._talvez_rolar)
        self._rolar_ao_crescer = True
        lay.addWidget(self.area, 1)

        entrada = QFrame(objectName="entrada")
        e = QHBoxLayout(entrada)
        e.setContentsMargins(12, 10, 12, 10)
        e.setSpacing(8)
        emoji = QToolButton(objectName="icone", text="☺")
        emoji.setStyleSheet("font-size: 24px;")
        emoji.setPopupMode(QToolButton.InstantPopup)
        emoji.setMenu(self._montar_seletor(emoji))
        self.estilo = QComboBox(objectName="estilo")
        for valor, rotulo in (("fala", "Fala"), ("grita", "Grita"), ("xinga", "Xinga")):
            self.estilo.addItem(rotulo, valor)
        self.texto = QPlainTextEdit(objectName="texto", placeholderText="Digite uma mensagem")
        self.texto.setFixedHeight(42)
        self.texto.setVerticalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.texto.textChanged.connect(self._ao_digitar)
        self.texto.keyPressEvent = self._tecla_texto
        enviar = QPushButton("➤", objectName="enviar")
        enviar.setFixedSize(44, 44)
        enviar.setCursor(Qt.PointingHandCursor)
        enviar.clicked.connect(self._enviar_texto)
        e.addWidget(emoji)
        e.addWidget(self.estilo)
        e.addWidget(self.texto, 1)
        e.addWidget(enviar)
        lay.addWidget(entrada)
        return conversa

    def _montar_seletor(self, dono) -> QMenu:
        menu = QMenu(dono)
        abas = QTabWidget()
        grade = QWidget()
        g = QGridLayout(grade)
        g.setSpacing(2)
        for i, emo in enumerate(EMOJIS):
            b = QToolButton(text=emo)
            b.setStyleSheet("QToolButton{border:none;font-size:22px;padding:4px;border-radius:8px}QToolButton:hover{background:#f0f2f5}")
            b.clicked.connect(lambda _=False, emo=emo: (self.texto.insertPlainText(emo), self.texto.setFocus()))
            g.addWidget(b, i // 8, i % 8)
        figs = QWidget()
        f = QGridLayout(figs)
        self.botoes_fig: dict[str, QToolButton] = {}
        for i, nome in enumerate(FIGURINHAS):
            b = QToolButton()
            b.setIconSize(QSize(64, 64))
            b.setToolTip("Enviar figurinha " + nome)
            b.setStyleSheet("QToolButton{border:none;border-radius:10px;padding:6px}QToolButton:hover{background:#f0f2f5}")
            b.clicked.connect(lambda _=False, nome=nome: (menu.close(), self._enviar(texto="", figurinha=nome)))
            self.botoes_fig[nome] = b
            f.addWidget(b, i // 3, i % 3)
        abas.addTab(grade, "Emojis")
        abas.addTab(figs, "Figurinhas")
        from PySide6.QtWidgets import QWidgetAction
        acao = QWidgetAction(menu)
        acao.setDefaultWidget(abas)
        menu.addAction(acao)
        menu.aboutToShow.connect(self._icones_figurinhas)
        return menu

    def _icones_figurinhas(self):
        for nome, b in self.botoes_fig.items():
            pix = self.imagens.obter(nome + ".png")
            if pix:
                b.setIcon(QIcon(pix))

    # ---------------------------------------------------------------- envio
    def _tecla_texto(self, evento):
        if evento.key() in (Qt.Key_Return, Qt.Key_Enter) and not evento.modifiers() & Qt.ShiftModifier:
            self._enviar_texto()
            return
        QPlainTextEdit.keyPressEvent(self.texto, evento)

    def _enviar_texto(self):
        texto = converter_emoticons(self.texto.toPlainText().strip())
        if not texto:
            return
        if len(texto) > 2000:
            QMessageBox.warning(self, "Mensagem longa", "A mensagem pode ter no máximo 2000 caracteres.")
            return
        self._enviar(texto=texto)
        self.texto.clear()
        self.estilo.setCurrentIndex(0)
        self.parar_digitando.stop()
        self._digitar(False)

    def _enviar(self, texto: str, figurinha: str | None = None):
        m = Mensagem(de=self.eu["nick"], para=self.conversa, texto=texto, estilo=self.estilo.currentData(), figurinha=figurinha)
        self._registrar(m, "pendente")
        self.conexao.enviar_mensagem(m)
        self._rolar_fim()

    def _ao_digitar(self):
        if self.texto.toPlainText():
            self._digitar(True)
            self.parar_digitando.start()

    def _digitar(self, ativo: bool):
        agora = time.time()
        if ativo and agora - self.ultimo_digitando < 2.5:
            return
        self.ultimo_digitando = agora if ativo else 0
        self.conexao.enviar(pacote("typing", para=self.conversa, ativo=ativo))

    def _demonstrar_erro(self):
        try:
            raise RuntimeError("Erro Python provocado para demonstração")
        except RuntimeError as erro:
            registrar_erro(self.config, self.cripto, "JanelaChat:demonstrar_erro", erro)
            self._aviso("⚠ Erro de demonstração enviado ao coletor de logs (client_python_errors.log)")

    def _detalhes(self):
        QMessageBox.information(self, "Conexão", (
            f"Middlewares (ordem de failover): {' → '.join(self.conexao.enderecos)}\n"
            f"Conectado a: {('middleware ' + self.servidor) if self.servidor else '—'}\n"
            f"Protocolo: JSON v1 em envelope AES-256-GCM (kid {self.cripto.kid})\n"
            f"Publicidade: multicast {self.config.texto('multicast.grupo', '239.255.10.10')}:{self.config.texto('multicast.porta', '6670')}\n"
            f"Servidor web: {self.imagens.web_base}"))

    # ---------------------------------------------------------------- protocolo
    def _processar(self, p: dict):
        op = p.get("op")
        if op == "welcome":
            self.servidor = p.get("servidor")
            voce = p.get("voce")
            if voce and voce != self.eu["nick"]:  # grafia canônica cadastrada ("ana" → "Ana")
                self.usuarios.pop(self.eu["nick"], None)
                self.eu["nick"] = voce
                self.usuarios[voce] = {**self.eu, "online": True, "cliente": "python"}
                self.meu_nome.setText(voce)
                self._atualizar_titulo()
            self._atualizar_usuarios(p.get("usuarios"))
            recebidas = []
            for dados in p.get("historico", []):
                m = Mensagem.de_json(dados)
                self._registrar(m, None, em_lote=True)
                if m.de != self.eu["nick"]:
                    recebidas.append(m.id)
            # ✓✓ cinza para o remetente: chegou a este aparelho (o middleware ignora repetidos).
            self.conexao.enviar_recibos(recebidas, "entregue")
            if p.get("publicidade"):
                self._anuncio(p["publicidade"])
            if p.get("aviso"):
                self._aviso("⚠ " + p["aviso"])
            self._reconstruir()
            self._marcar_lidas()
        elif op == "message":
            m = Mensagem.de_json(p["msg"])
            nova = m.id not in self.mensagens
            self._registrar(m, None)
            conversa = m.conversa_para(self.eu["nick"])
            if nova and m.de != self.eu["nick"]:
                # Conversa aberta com a janela em foco = lida (✓✓ azul); senão só entregue (✓✓ cinza).
                if conversa == self.conversa and self.isActiveWindow():
                    self.lidas_enviadas.add(m.id)
                    self.conexao.enviar_recibos([m.id], "lida")
                else:
                    self.conexao.enviar_recibos([m.id], "entregue")
            if nova and m.de != self.eu["nick"] and (conversa != self.conversa or not self.isActiveWindow()):
                self.nao_lidas[conversa] = self.nao_lidas.get(conversa, 0) + 1
                self._atualizar_lista()
                self._atualizar_titulo()
                if not self.isActiveWindow():
                    QApplication.alert(self)
            if self.digitando.get(conversa, {}).pop(m.de, None):
                self._atualizar_cabecalho()
        elif op == "ack":
            m = self.mensagens.get(p.get("id"))
            if p.get("ok"):
                if m:
                    m.criadoEm = p.get("criadoEm") or m.criadoEm
                    m.servidor = p.get("servidor") or m.servidor
                self._situacao(p.get("id"), "enviada")
            else:
                self._situacao(p.get("id"), "erro")
                self._aviso("⚠ " + (p.get("erro") or "Mensagem recusada") + " — clique em reenviar")
        elif op == "receipt":
            if ORDEM_SITUACAO.get(p.get("estado"), 0) > 0:
                self._situacao(p.get("id"), p["estado"])
        elif op == "presence":
            self._atualizar_usuarios(p.get("usuarios"))
            self._atualizar_cabecalho()
        elif op == "typing":
            de = p.get("de")
            conversa = SALA_GERAL if p.get("para") == SALA_GERAL else de
            if p.get("ativo"):
                self.digitando.setdefault(conversa, {})[de] = time.time() + 6
            else:
                self.digitando.get(conversa, {}).pop(de, None)
            self._atualizar_lista()
            self._atualizar_cabecalho()
        elif op == "error":
            if p.get("codigo") in ("senha-incorreta", "senha-curta", "nick-invalido", "muitas-tentativas"):
                self._sair(p.get("texto") or "Login recusado")
                return
            self._aviso("⚠ Middleware: " + p.get("texto", "erro"))

    def _mudou_estado(self, estado: str, servidor, endereco, detalhe: str):
        if estado == CONECTADO:
            self.servidor = servidor
            reserva = servidor != "A"
            self._aviso((f"🔁 Failover: conectado ao middleware {servidor} (reserva)" if reserva
                         else f"🔒 Conectado ao middleware {servidor} (principal)") + f" · {endereco}")
            self._banner(f"Conectado ao middleware reserva {servidor} ({endereco}). As conversas continuam normalmente."
                         if reserva else None, reserva=True)
            self.status.setText(f"● online · middleware {servidor} ({'reserva' if reserva else 'principal'})")
            self.status.setStyleSheet("font-size: 12px; color: #1fa855; background: transparent;")
        elif estado == DESCONECTADO:
            self._aviso(f"⚠ {detalhe} — reconectando automaticamente…")
            self._banner("Sem conexão com o middleware. Procurando o principal e o reserva…")
            self.status.setText("● reconectando…")
            self.status.setStyleSheet("font-size: 12px; color: #d48806; background: transparent;")
        elif estado == CONECTANDO and self.servidor is None:
            self.status.setText(f"● conectando a {endereco}…")

    # ---------------------------------------------------------------- modelo
    def _registrar(self, m: Mensagem, situacao: str | None, em_lote: bool = False):
        existente = self.mensagens.get(m.id)
        if existente:
            existente.criadoEm = m.criadoEm or existente.criadoEm
            existente.servidor = m.servidor or existente.servidor
            if self.situacao.get(m.id) in ("pendente", "erro"):
                self._situacao(m.id, "enviada")
            if ORDEM_SITUACAO.get(m.estado, 0) > 0:
                self._situacao(m.id, m.estado)
            return
        self.mensagens[m.id] = m
        self.situacao[m.id] = situacao or (m.estado if ORDEM_SITUACAO.get(m.estado, 0) > 0 else "enviada")
        self.usuarios.setdefault(m.de, {"nick": m.de, "avatar": "sinal-de-interrogacao.png", "cor": "#1f7aec"})
        if em_lote:
            return
        if m.conversa_para(self.eu["nick"]) == self.conversa:
            lista = self._mensagens_de(self.conversa)
            if lista[-1] is m:
                barra = self.area.verticalScrollBar()
                self._rolar_ao_crescer = barra.value() >= barra.maximum() - 80 or m.de == self.eu["nick"]
                anterior = lista[-2] if len(lista) > 1 else None
                if anterior is None or dia(chave(anterior)) != dia(chave(m)):
                    self._adicionar_chip(rotulo_dia(dia(chave(m))), aviso=False)
                    anterior = None
                if self._termina_em_chip():
                    anterior = None
                self._adicionar_balao(m, anterior)
            else:
                self._reconstruir()
        self._atualizar_lista()

    def _situacao(self, id_mensagem: str, situacao: str):
        if id_mensagem not in self.mensagens:
            return
        atual = ORDEM_SITUACAO.get(self.situacao.get(id_mensagem), 0)
        if atual > 0 and ORDEM_SITUACAO.get(situacao, 0) < atual:
            return  # o recibo pode chegar antes do ack: ✓ → ✓✓ → ✓✓ azul nunca regride
        self.situacao[id_mensagem] = situacao
        balao = self.baloes.get(id_mensagem)
        if balao:
            balao.atualizar_meta()

    def _marcar_lidas(self):
        """Conversa aberta + janela em foco: as mensagens dos outros nela ficam lidas (✓✓ azul para eles)."""
        if not self.isActiveWindow():
            return
        ids = [m.id for m in self._mensagens_de(self.conversa)
               if m.de != self.eu["nick"] and m.id not in self.lidas_enviadas]
        self.lidas_enviadas.update(ids)
        self.conexao.enviar_recibos(ids, "lida")

    def _mensagens_de(self, conversa: str) -> list[Mensagem]:
        return sorted((m for m in self.mensagens.values() if m.conversa_para(self.eu["nick"]) == conversa), key=chave)

    def _atualizar_usuarios(self, lista):
        if lista is None:
            return
        for u in self.usuarios.values():
            u["online"] = False
        for u in lista:
            self.usuarios[u["nick"]] = u
        self._atualizar_lista()

    def _aviso(self, texto: str):
        self.avisos.append((int(time.time() * 1000), texto))
        barra = self.area.verticalScrollBar()
        self._rolar_ao_crescer = barra.value() >= barra.maximum() - 80
        self._adicionar_chip(texto, aviso=True)

    # ---------------------------------------------------------------- renderização
    def _limpar(self):
        while self.coluna.count() > 1:
            item = self.coluna.takeAt(1)
            if item.widget():
                item.widget().deleteLater()
        self.baloes.clear()
        self.figurinhas_pendentes.clear()

    def _termina_em_chip(self) -> bool:
        if self.coluna.count() <= 1:
            return True
        w = self.coluna.itemAt(self.coluna.count() - 1).widget()
        return not isinstance(w, Balao)

    def _adicionar_chip(self, texto: str, aviso: bool):
        caixa = QWidget()
        h = QHBoxLayout(caixa)
        h.setContentsMargins(20, 8, 20, 4)
        rotulo = QLabel(texto, objectName="chipAviso" if aviso else "chip")
        rotulo.setTextFormat(Qt.PlainText)  # avisos podem conter texto vindo do servidor
        rotulo.setWordWrap(True)
        rotulo.setAlignment(Qt.AlignCenter)
        h.addStretch()
        h.addWidget(rotulo)
        h.addStretch()
        self.coluna.addWidget(caixa)

    def _adicionar_balao(self, m: Mensagem, anterior: Mensagem | None):
        continuacao = anterior is not None and anterior.de == m.de and chave(m) - chave(anterior) < 300000
        mostrar_nome = self.conversa == SALA_GERAL and m.de != self.eu["nick"] and not continuacao
        balao = Balao(self, m, mostrar_nome, not continuacao)
        self.baloes[m.id] = balao
        self.coluna.addWidget(balao)

    def _reconstruir(self):
        self._limpar()
        avisos = list(self.avisos)
        a = 0
        anterior = None
        dia_anterior = None
        for m in self._mensagens_de(self.conversa):
            while a < len(avisos) and avisos[a][0] <= chave(m):
                self._adicionar_chip(avisos[a][1], aviso=True)
                a += 1
                anterior = None
            d = dia(chave(m))
            if d != dia_anterior:
                self._adicionar_chip(rotulo_dia(d), aviso=False)
                dia_anterior = d
                anterior = None
            self._adicionar_balao(m, anterior)
            anterior = m
        for _, texto in avisos[a:]:
            self._adicionar_chip(texto, aviso=True)
        self._rolar_fim()
        self._atualizar_cabecalho()

    def _rolar_fim(self):
        self._rolar_ao_crescer = True
        QTimer.singleShot(0, lambda: self.area.verticalScrollBar().setValue(self.area.verticalScrollBar().maximum()))

    def _talvez_rolar(self, _minimo, maximo):
        if self._rolar_ao_crescer:
            self.area.verticalScrollBar().setValue(maximo)

    def eventFilter(self, objeto, evento):
        # Largura dos balões acompanha o viewport (janela redimensionada OU divisor arrastado).
        if objeto is self.area.viewport() and evento.type() == QEvent.Resize:
            largura = self.area.viewport().width()
            for b in self.baloes.values():
                b.ajustar_largura(largura)
        return super().eventFilter(objeto, evento)

    def _ao_carregar_imagem(self, _arquivo: str) -> None:
        QTimer.singleShot(50, self, self._imagens_chegaram)

    def _imagens_chegaram(self):
        for rotulo, arquivo in list(self.figurinhas_pendentes):
            pix = self.imagens.obter(arquivo)
            if pix:
                rotulo.setPixmap(pix.scaled(120, 120, Qt.KeepAspectRatio, Qt.SmoothTransformation))
                self.figurinhas_pendentes.remove((rotulo, arquivo))
        self.meu_avatar.setPixmap(circular(self.imagens.obter(self.eu["avatar"]), 40, self.eu["nick"], self.eu["cor"]))
        self._atualizar_lista()
        self._atualizar_cabecalho()

    def _atualizar_lista(self):
        filtro = self.busca.text().strip().lower()
        ultimas: dict[str, Mensagem] = {}
        for m in self.mensagens.values():
            c = m.conversa_para(self.eu["nick"])
            if c not in ultimas or chave(m) >= chave(ultimas[c]):
                ultimas[c] = m
        online = sum(1 for u in self.usuarios.values() if u.get("online"))
        privadas = [u for n, u in self.usuarios.items() if n != self.eu["nick"]]
        privadas.sort(key=lambda u: (-(chave(ultimas[u["nick"]]) if u["nick"] in ultimas else 0),
                                     not u.get("online"), u["nick"].lower()))
        itens = [(SALA_GERAL, "Sala geral", None)] + [(u["nick"], u["nick"], u) for u in privadas]
        posicao = self.lista.verticalScrollBar().value()  # a lista é recriada: preserva a rolagem
        self.lista.setUpdatesEnabled(False)
        self.lista.clear()
        for ident, titulo, u in itens:
            if filtro and filtro not in titulo.lower():
                continue
            ultima = ultimas.get(ident)
            dig = self.digitando.get(ident)
            if dig:
                previa = (", ".join(dig) + " digitando…") if ident == SALA_GERAL else "digitando…"
            elif ultima:
                autor = "Você: " if ultima.de == self.eu["nick"] else (ultima.de + ": " if ident == SALA_GERAL else "")
                previa = autor + (ultima.texto.replace("\n", " ") if ultima.texto else "🖼 Figurinha")
            elif ident == SALA_GERAL:
                previa = f"{online} participante(s) online"
            else:
                previa = "online" if u.get("online") else visto_por_ultimo(u.get("vistoEm", 0))
            if u is None:
                avatar = icone_grupo(49)
            else:
                avatar = circular(self.imagens.obter(u.get("avatar", "")), 49, u["nick"], u.get("cor", "#1f7aec"))
            widget = ItemConversa(avatar, titulo, previa, hora_lista(chave(ultima)) if ultima else "",
                                  self.nao_lidas.get(ident, 0), bool(u and u.get("online")), bool(dig))
            item = QListWidgetItem()
            item.setData(Qt.UserRole, ident)
            item.setSizeHint(QSize(300, 72))
            self.lista.addItem(item)
            self.lista.setItemWidget(item, widget)
            if ident == self.conversa:
                item.setSelected(True)
        self.lista.setUpdatesEnabled(True)
        self.lista.verticalScrollBar().setValue(posicao)

    def _atualizar_cabecalho(self):
        dig = self.digitando.get(self.conversa) or {}
        if self.conversa == SALA_GERAL:
            self.titulo.setText("Sala geral")
            self.avatar_conversa.setPixmap(icone_grupo(40))
            online = ["você" if u["nick"] == self.eu["nick"] else f"{u['nick']} ({ROTULO_CLIENTE.get(u.get('cliente'), '?')})"
                      for u in self.usuarios.values() if u.get("online")]
            texto = (", ".join(dig) + " digitando…") if dig else (", ".join(online) or "ninguém online")
        else:
            u = self.usuarios.get(self.conversa, {})
            self.titulo.setText(self.conversa)
            self.avatar_conversa.setPixmap(circular(self.imagens.obter(u.get("avatar", "")), 40, self.conversa, u.get("cor", "#1f7aec")))
            texto = "digitando…" if dig else (f"online · cliente {ROTULO_CLIENTE.get(u.get('cliente'), '?')}" if u.get("online")
                                              else visto_por_ultimo(u.get("vistoEm", 0)))
        self.subtitulo.setText(texto)
        self.subtitulo.setStyleSheet(f"color: {'#1fa855' if dig else '#667781'}; font-size: 13px; background: transparent;")

    def _abrir(self, ident: str):
        if ident != SALA_GERAL and ident not in self.usuarios:
            return
        if self.conversa != ident and self.texto.toPlainText():
            self._digitar(False)
        self.conversa = ident
        self.nao_lidas.pop(ident, None)
        self._atualizar_titulo()
        self._marcar_lidas()
        self._reconstruir()
        self._atualizar_lista()
        self.texto.setFocus()

    def _atualizar_titulo(self):
        total = sum(self.nao_lidas.values())
        self.setWindowTitle(("(%d) " % total if total else "") + f"Bate-papo SD — {self.eu['nick']} (Python)")

    def _banner(self, texto: str | None, reserva: bool = False):
        self.banner.setVisible(bool(texto))
        if texto:
            self.banner.setText(texto)
            self.banner.setProperty("reserva", "true" if reserva else "false")
            self.banner.style().unpolish(self.banner)
            self.banner.style().polish(self.banner)

    def _expirar_digitando(self):
        agora = time.time()
        mudou = False
        for m in self.digitando.values():
            for nick in [n for n, t in m.items() if t < agora]:
                del m[nick]
                mudou = True
        if mudou:
            self._atualizar_lista()
            self._atualizar_cabecalho()

    def changeEvent(self, evento):
        super().changeEvent(evento)
        if evento.type() == QEvent.Type.ActivationChange and hasattr(self, "conexao"):
            self._marcar_lidas()
        if self.isActiveWindow() and self.nao_lidas.pop(self.conversa, None):
            self._atualizar_lista()
            self._atualizar_titulo()

    # ---------------------------------------------------------------- publicidade
    def _anuncio(self, aviso: dict):
        seq = aviso.get("seq", 0)
        arquivo = aviso.get("arquivo") or ""
        if (seq, aviso.get("emitidoEm")) == self.seq_anuncio or not arquivo.replace(".", "").replace("-", "").replace("_", "").isalnum():
            return
        self.seq_anuncio = (seq, aviso.get("emitidoEm"))
        emissor = aviso.get("emissor", "?")
        url = f"{self.imagens.web_base}/publicidade/{arquivo}"

        def baixar_anuncio():
            try:
                self.ponte.imagem_anuncio.emit(seq, baixar(url), emissor)
            except OSError:
                self.ponte.imagem_anuncio.emit(seq, b"", f"{arquivo}|indisponível")

        threading.Thread(target=baixar_anuncio, daemon=True).start()

    def _mostrar_anuncio(self, seq: int, dados: bytes, emissor: str):
        if not dados:
            self.legenda_pub.setText(f"Anúncio #{seq} ({emissor.split('|')[0]}): servidor web indisponível")
            return
        if self.filme_anuncio:
            self.filme_anuncio.stop()
        self._buffer = QBuffer()
        self._buffer.setData(QByteArray(dados))
        self._buffer.open(QIODevice.ReadOnly)
        filme = QMovie(self._buffer, QByteArray(b"gif"))
        largura = self.imagem_pub.width()
        filme.setScaledSize(QSize(largura, int(largura / 3)))
        self.imagem_pub.setFixedHeight(int(largura / 3))
        self.imagem_pub.setMovie(filme)
        filme.start()
        self.filme_anuncio = filme
        self.legenda_pub.setText(f"Patrocinado · #{seq} · multicast do middleware {emissor}")

    def _sair(self, motivo: str) -> None:
        self._motivo_saida = motivo
        self.close()

    def closeEvent(self, evento):
        try:
            self.imagens.carregada.disconnect(self._ao_carregar_imagem)
        except (RuntimeError, TypeError):
            pass
        self.conexao.fechar()
        self.receptor.fechar()
        super().closeEvent(evento)
        if self._motivo_saida is not None:
            self.voltar_ao_login.emit(self._motivo_saida)
        else:
            QApplication.quit()


# Candidatas em ordem de preferência (coloridas primeiro). A "Noto Color Emoji" atual do Fedora é
# COLRv1, formato que o Qt do PySide6 desenha EM BRANCO: cada fonte é testada antes de entrar no estilo.
FONTES_EMOJI = ["Noto Color Emoji", "Segoe UI Emoji", "Apple Color Emoji", "Twemoji", "Noto Emoji", "Symbola"]


def _pintar(familia: str | None, texto: str) -> QImage:
    imagem = QImage(40, 40, QImage.Format.Format_ARGB32)
    imagem.fill(Qt.GlobalColor.transparent)
    fonte = QFont(familia) if familia else QFont()
    fonte.setPixelSize(24)
    fonte.setStyleStrategy(QFont.StyleStrategy.NoFontMerging)  # sem fallback: testa só esta fonte
    pintor = QPainter(imagem)
    pintor.setFont(fonte)
    pintor.setPen(QColor("black"))
    pintor.drawText(imagem.rect(), Qt.AlignmentFlag.AlignCenter, texto)
    pintor.end()
    return imagem


def _desenha_emoji(familia: str) -> bool:
    """True se o Qt desenha o emoji com a fonte (nem em branco, nem o quadradinho de glifo ausente)."""
    if familia not in QFontDatabase.families():
        return False
    emoji = _pintar(familia, "😀")
    vazio = all(emoji.pixelColor(x, y).alpha() == 0 for x in range(0, 40, 2) for y in range(0, 40, 2))
    return not vazio and emoji != _pintar(familia, "\U0010FFFD")


def estilo_com_emojis() -> str:
    familias = [f for f in FONTES_EMOJI if _desenha_emoji(f)]
    return ESTILO.replace("@EMOJI@", "".join(f"'{f}', " for f in familias))


def executar(argv: list[str]) -> int:
    if sys.platform.startswith("linux"):
        # Qt >= 6.9 manda todo emoji para a fonte de emoji do sistema, ignorando o font-family; no
        # Linux ela costuma ser a Noto Color Emoji COLRv1, que sai em branco. Sem o segmentador, vale
        # o fallback normal, filtrado por estilo_com_emojis(). Precisa ser definido ANTES do QApplication.
        os.environ.setdefault("QT_DISABLE_EMOJI_SEGMENTER", "1")
    app = QApplication(argv)
    app.setApplicationName("Bate-papo SD (Python)")
    app.setStyleSheet(estilo_com_emojis())
    fonte = QFont(app.font())
    fonte.setPointSizeF(10.5)
    app.setFont(fonte)
    config = Configuracao()
    cripto = Cripto.de_configuracao(config)
    imagens = Imagens(config.texto("web.base", "http://127.0.0.1:8080"))
    login = TelaLogin(config, imagens)
    janelas = []

    def entrar(perfil: dict):
        janela = JanelaChat(config, cripto, imagens, perfil)
        janela.setGeometry(login.geometry())
        janela.voltar_ao_login.connect(lambda motivo: voltar(janela, motivo))
        janela.show()
        janelas.append(janela)
        login.hide()

    def voltar(janela, motivo: str):
        login.mostrar_erro(motivo)
        login.setGeometry(janela.geometry())
        login.show()
        janela.deleteLater()
        janelas.remove(janela)

    app.setQuitOnLastWindowClosed(False)  # trocar chat ↔ login não encerra; fechar no X encerra
    login.entrou.connect(entrar)
    login.show()
    return app.exec()
