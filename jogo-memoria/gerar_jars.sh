#!/usr/bin/env bash
# Linux: gera o JAR executável do jogo (equivalente ao gerar_jars.ps1 do Windows), sem IDE.
# Uso, dentro da pasta jogo-memoria:   bash gerar_jars.sh
# Saída: jars/memoria-rmi.jar (os iniciadores jars/*.sh e os atalhos de atalhos/ já vêm no repositório).
set -euo pipefail
RAIZ=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
BUILD="$RAIZ/jars/build"
JAVAC=${JAVA_HOME:+$JAVA_HOME/bin/}javac
JAR=${JAVA_HOME:+$JAVA_HOME/bin/}jar
rm -rf "$BUILD"
mkdir -p "$BUILD/classes"

# 1) compila o código (Java 21: virtual threads)
echo "== compilando"
find "$RAIZ/src/main/java" -name '*.java' > "$BUILD/fontes.txt"
"$JAVAC" --release 21 -encoding UTF-8 -nowarn -d "$BUILD/classes" @"$BUILD/fontes.txt"

# 2) copia a interface web (HTML, CSS, JS, cartas) para dentro do JAR
cp -R "$RAIZ/web" "$BUILD/classes/web"

# 3) empacota com a classe principal no manifesto
echo "== empacotando"
"$JAR" --create --file "$RAIZ/jars/memoria-rmi.jar" --main-class br.ufci.memoria.Main -C "$BUILD/classes" .
rm -rf "$BUILD"
chmod +x "$RAIZ"/jars/*.sh
echo "OK: $RAIZ/jars/memoria-rmi.jar"
