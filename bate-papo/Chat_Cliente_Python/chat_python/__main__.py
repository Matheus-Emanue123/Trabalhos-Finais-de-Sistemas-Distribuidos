"""Uso: python3 -m chat_python   (a partir de Chat_Cliente_Python/ ou via scripts/run_standalone.sh python)."""
import sys

from .interface import executar

if __name__ == "__main__":
    sys.exit(executar(sys.argv))
