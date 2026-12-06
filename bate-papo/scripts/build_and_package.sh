#!/usr/bin/env bash
# Compila e empacota tudo SEM IDE e sem Maven (JDK 21+; GlassFish só para o WAR do chat web):
#   dist/middleware.jar      middleware (A ou B, conforme -Dchat.config)
#   dist/client-desktop.jar  cliente Java Swing
#   dist/chat.war            cliente web (JSP + gateway WebSocket)
#   dist/figurinhas.war      avatares/figurinhas (também publicados como pasta expandida)
#   dist/publicidade.war     anúncios (também publicados como pasta expandida)
# O cliente Python não é compilado: roda com python3 (ver Chat_Cliente_Python/).
# Uso: build_and_package.sh [--nova-chave]   (--nova-chave só no primeiro host, se ainda não há chave)
# Alternativa a compilar em cada host: compile em um e copie dist/, config/ e lib/ para os demais.
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$ROOT"

GSON=$(ls lib/gson-*.jar)
MYSQL=$(ls lib/mysql-connector-j-*.jar)
GLASSFISH_HOME=${GLASSFISH_HOME:-$HOME/Programs/glassfish-8.0.5/glassfish8}
MODULES=""
if [[ -d "$GLASSFISH_HOME/glassfish/modules" ]]; then
    MODULES="$GLASSFISH_HOME/glassfish/modules/*"
elif [[ -d "$GLASSFISH_HOME/modules" ]]; then
    MODULES="$GLASSFISH_HOME/modules/*"
else
    # Hosts que só rodam middleware/desktop não precisam do GlassFish: o WAR do chat é pulado.
    printf 'Aviso: GlassFish não encontrado (GLASSFISH_HOME); dist/chat.war não será gerado.
' >&2
fi

# A chave é a MESMA em todos os hosts: gere uma vez (scripts/gerar_chave.sh) e copie config/chave.aes.
# O build não inventa uma chave nova em silêncio, senão este host não conversaria com os outros.
if [[ ! -f config/chave.aes ]]; then
    if [[ ${1:-} == --nova-chave ]]; then
        bash scripts/gerar_chave.sh
    else
        printf 'Falta config/chave.aes. Copie a chave usada pelos outros hosts ou, no primeiro host,
' >&2
        printf 'rode: bash scripts/build_and_package.sh --nova-chave   (ou bash scripts/gerar_chave.sh)
' >&2
        exit 1
    fi
fi
rm -rf build/comum build/middleware build/desktop build/web build/figurinhas build/publicidade
mkdir -p build/comum build/middleware build/desktop build/web/WEB-INF/classes build/web/WEB-INF/lib build/figurinhas build/publicidade dist
JAVAC=(javac -encoding UTF-8 --release 21 -Xlint:-options)

# Descompacta bibliotecas dentro do JAR final ("fat jar"): java -jar sem classpath externo.
embutir() {
    local destino=$1; shift
    for jar in "$@"; do
        (cd "$destino" && jar xf "$ROOT/$jar")
    done
    rm -rf "$destino/META-INF/MANIFEST.MF" "$destino"/META-INF/*.SF "$destino"/META-INF/*.RSA "$destino"/META-INF/*.DSA
}

# Configuração padrão e chave embutidas (podem ser sobrescritas por config/ ou -Dchat.*).
configurar() {
    cp config/chat.properties "$1/chat.properties"
    cp config/chave.aes "$1/chave.aes"
}

echo "[1/6] Módulo comum (protocolo JSON, AES-GCM, failover)"
find Chat_Comum/src -name '*.java' > build/comum-sources.txt
"${JAVAC[@]}" -cp "$GSON" -d build/comum @build/comum-sources.txt

echo "[2/6] Middleware"
find Chat_Middleware_Service/src/main/java -maxdepth 1 -name '*.java' > build/middleware-sources.txt
"${JAVAC[@]}" -cp "build/comum:$GSON:$MYSQL" -d build/middleware @build/middleware-sources.txt
cp -R build/comum/. build/middleware/
embutir build/middleware "$GSON" "$MYSQL"
cp -R Chat_Middleware_Service/src/main/resources/images build/middleware/
configurar build/middleware
jar --create --file dist/middleware.jar --main-class Run -C build/middleware .

echo "[3/6] Cliente desktop"
find Chat_Cliente_Desktop/src -maxdepth 1 -name '*.java' > build/desktop-sources.txt
"${JAVAC[@]}" -cp "build/comum:$GSON" -d build/desktop @build/desktop-sources.txt
cp -R build/comum/. build/desktop/
embutir build/desktop "$GSON"
# Cópia local dos avatares/figurinhas: usada só se o servidor web estiver fora do ar.
mkdir -p build/desktop/images
cp Chat_Cliente_Desktop/src/images/*.png Chat_Cliente_Web/src/main/webapp/images/*.png build/desktop/images/
configurar build/desktop
jar --create --file dist/client-desktop.jar --main-class Run -C build/desktop .

echo "[4/6] Cliente web (WAR)"
if [[ -n $MODULES ]]; then
    cp -R Chat_Cliente_Web/src/main/webapp/. build/web/
    find Chat_Cliente_Web/src/main/java -name '*.java' > build/web-sources.txt
    "${JAVAC[@]}" -cp "build/comum:$GSON:$MODULES" -d build/web/WEB-INF/classes @build/web-sources.txt
    cp -R build/comum/. build/web/WEB-INF/classes/
    cp "$GSON" build/web/WEB-INF/lib/
    configurar build/web/WEB-INF/classes
    jar --create --file dist/chat.war -C build/web .
else
    echo "      (pulado: sem GlassFish neste host)"
fi

echo "[5/6] Figurinhas (pasta única servida por HTTP aos três clientes)"
cp Chat_Cliente_Desktop/src/images/*.png build/figurinhas/
cp Chat_Cliente_Web/src/main/webapp/images/*.png build/figurinhas/
mkdir -p build/figurinhas/WEB-INF
printf '<web-app xmlns="https://jakarta.ee/xml/ns/jakartaee" version="6.0"/>\n' > build/figurinhas/WEB-INF/web.xml
jar --create --file dist/figurinhas.war -C build/figurinhas .

echo "[6/6] Publicidade (GIFs gerados se ainda não existirem)"
if ! ls Publicidade/*.gif >/dev/null 2>&1; then
    java scripts/GerarPublicidade.java Publicidade
fi
cp Publicidade/* build/publicidade/
mkdir -p build/publicidade/WEB-INF
printf '<web-app xmlns="https://jakarta.ee/xml/ns/jakartaee" version="6.0"/>\n' > build/publicidade/WEB-INF/web.xml
jar --create --file dist/publicidade.war -C build/publicidade .

printf 'Gerados: dist/middleware.jar dist/client-desktop.jar dist/chat.war dist/figurinhas.war dist/publicidade.war\n'
