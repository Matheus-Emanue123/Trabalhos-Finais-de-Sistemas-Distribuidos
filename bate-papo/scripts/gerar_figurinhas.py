"""Gera avatares e figurinhas em 256x256 (PNG transparente) com a fonte Noto Color Emoji.

Uso: python3 scripts/gerar_figurinhas.py     (precisa de google-chrome ou chromium e da fonte)
Os PNGs vão para Chat_Cliente_Desktop/src/images e Chat_Cliente_Web/src/main/webapp/images;
o build os publica em /figurinhas. Fonte: Noto Color Emoji (Google, licença SIL OFL 1.1).
Os arquivos gerados já estão versionados: só é preciso rodar para trocar as figuras.
"""
import shutil
import subprocess
import sys
import tempfile
import urllib.parse
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent
DESKTOP = RAIZ / "Chat_Cliente_Desktop" / "src" / "images"
WEB = RAIZ / "Chat_Cliente_Web" / "src" / "main" / "webapp" / "images"
FIGURAS = {
    DESKTOP: {"coracao": "❤️", "beijo": "😘", "dinheiro": "💰", "homem": "👨", "menina": "👧", "sinal-de-interrogacao": "❓"},
    WEB: {"manIcon": "🧔", "woman": "👩", "neutralIcon": "🧑"},
}
PAGINA = """<!doctype html><html><head><meta charset="utf-8"><style>html,body{margin:0;background:transparent}
div{width:256px;height:256px;display:flex;align-items:center;justify-content:center;font:200px/1 "Noto Color Emoji"}
</style></head><body><div id="e"></div><script>
document.getElementById('e').textContent=decodeURIComponent(location.hash.slice(1))</script></body></html>"""


def main() -> int:
    navegador = shutil.which("google-chrome") or shutil.which("chromium") or shutil.which("chromium-browser")
    if not navegador:
        print("Instale google-chrome ou chromium (renderiza os emojis coloridos).")
        return 1
    with tempfile.TemporaryDirectory() as tmp:
        pagina = Path(tmp) / "figura.html"
        pagina.write_text(PAGINA, encoding="utf-8")
        for pasta, figuras in FIGURAS.items():
            for nome, emoji in figuras.items():
                destino = pasta / f"{nome}.png"
                subprocess.run([navegador, "--headless=new", "--disable-gpu", "--no-sandbox", f"--user-data-dir={tmp}/perfil",
                                "--hide-scrollbars", "--default-background-color=00000000", "--window-size=256,256",
                                f"--screenshot={destino}", f"file://{pagina}#{urllib.parse.quote(emoji)}"],
                               check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=60)
                print("gerado", destino.relative_to(RAIZ))
    return 0


if __name__ == "__main__":
    sys.exit(main())
