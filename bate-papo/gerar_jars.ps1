# Compila e empacota o bate-papo no Windows, sem IDE e sem Maven (equivalente a scripts/build_and_package.sh).
# Rodar no PowerShell, dentro da pasta bate-papo:
#   powershell -ExecutionPolicy Bypass -File .\gerar_jars.ps1              (usa a chave config\chave.aes existente)
#   powershell -ExecutionPolicy Bypass -File .\gerar_jars.ps1 -NovaChave   (só no 1º host: gera a chave AES)
# Saída (pasta dist\):
#   middleware.jar, client-desktop.jar, chat.war, figurinhas.war, publicidade.war
#   + "Iniciar Middleware A.bat", "Iniciar Middleware B.bat", "Iniciar Cliente Desktop.bat",
#     "Iniciar Cliente Python.bat", "Publicar Web (GlassFish).bat", "Iniciar Bancos (Docker).bat"
# Requisitos: JDK 21 (C:\Program Files\Java\jdk-21 ou JAVA_HOME); GlassFish 8 (GLASSFISH_HOME) só para o chat.war.

param([switch]$NovaChave)

$ErrorActionPreference = "Stop"
$RAIZ = $PSScriptRoot
Set-Location $RAIZ

# ---------------------------------------------------------------- JDK
# Procura um JDK 21+ com javac: JAVA_HOME (aceita também a pasta ...\bin), a instalação padrão,
# as pastas dos distribuidores mais comuns e, por último, o javac que estiver no PATH.
function Encontrar-JDK {
    $candidatos = @()
    if ($env:JAVA_HOME) {
        $home_ = $env:JAVA_HOME.Trim('"').TrimEnd('\')
        $candidatos += $home_
        if ((Split-Path $home_ -Leaf) -ieq "bin") { $candidatos += (Split-Path $home_ -Parent) }
    }
    $candidatos += "C:\Program Files\Java\jdk-21"
    foreach ($base in @("C:\Program Files\Java", "C:\Program Files\Eclipse Adoptium", "C:\Program Files\Microsoft",
                        "C:\Program Files\Zulu", "C:\Program Files\Amazon Corretto", "C:\Program Files\BellSoft")) {
        if (Test-Path $base) {
            $candidatos += (Get-ChildItem $base -Directory -ErrorAction SilentlyContinue |
                            Where-Object { $_.Name -match 'jdk-?(2[1-9]|[3-9]\d)' } |
                            Sort-Object Name -Descending).FullName
        }
    }
    $javac = Get-Command javac.exe -ErrorAction SilentlyContinue
    if ($javac) { $candidatos += (Split-Path (Split-Path $javac.Source -Parent) -Parent) }
    foreach ($c in $candidatos) {
        if ($c -and (Test-Path (Join-Path $c "bin\javac.exe"))) { return $c }
    }
    return $null
}

$JDK = Encontrar-JDK
if (-not $JDK) {
    throw "JDK 21 não encontrado. Instale o JDK 21 ou defina JAVA_HOME com a pasta do JDK (ex.: C:\Program Files\Java\jdk-21, sem o \bin) e abra um novo PowerShell."
}
Write-Host "== JDK: $JDK"
$JAVAC = Join-Path $JDK "bin\javac.exe"
$JAR = Join-Path $JDK "bin\jar.exe"
$JAVA = Join-Path $JDK "bin\java.exe"
$SEP = ";"

$GSON = (Get-ChildItem "$RAIZ\lib" -Filter "gson-*.jar" | Select-Object -First 1).FullName
$MYSQL = (Get-ChildItem "$RAIZ\lib" -Filter "mysql-connector-j-*.jar" | Select-Object -First 1).FullName

# GlassFish: só necessário para compilar o gateway web (APIs Jakarta WebSocket/Servlet).
$GLASSFISH = $env:GLASSFISH_HOME
if (-not $GLASSFISH) { $GLASSFISH = "C:\glassfish8" }
$MODULOS = $null
foreach ($m in @("$GLASSFISH\glassfish\modules", "$GLASSFISH\modules", "$GLASSFISH\glassfish8\glassfish\modules")) {
    if (Test-Path $m) { $MODULOS = "$m\*"; break }
}
if (-not $MODULOS) { Write-Warning "GlassFish não encontrado (GLASSFISH_HOME): dist\chat.war não será gerado." }

function Executar([string]$exe, [string[]]$argumentos, [string]$erro) {
    & $exe @argumentos
    if ($LASTEXITCODE -ne 0) { throw $erro }
}

function Compilar([string]$destino, [string]$classpath, [string[]]$fontes) {
    $lista = Join-Path $RAIZ "build\fontes.txt"
    # Arquivo de argumentos do javac: aspas em cada caminho (pastas com espaço) e barras normais.
    $fontes | ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' } | Set-Content -Encoding ASCII $lista
    Executar $JAVAC @("-encoding", "UTF-8", "--release", "21", "-nowarn", "-cp", $classpath, "-d", $destino, "@$lista") "falha ao compilar $destino"
}

# "Fat jar": as bibliotecas vão descompactadas dentro do JAR (java -jar sem classpath externo).
function Embutir([string]$destino, [string[]]$jars) {
    Push-Location $destino
    try {
        foreach ($j in $jars) { Executar $JAR @("xf", $j) "falha ao extrair $j" }
        Remove-Item -Force -ErrorAction SilentlyContinue "META-INF\MANIFEST.MF", "META-INF\*.SF", "META-INF\*.RSA", "META-INF\*.DSA"
    } finally { Pop-Location }
}

# Configuração padrão e chave embutidas (podem ser sobrescritas por config\ ou -Dchat.*).
function Configurar([string]$destino) {
    Copy-Item "$RAIZ\config\chat.properties" "$destino\chat.properties"
    Copy-Item "$RAIZ\config\chave.aes" "$destino\chave.aes"
}

function WebXmlVazio([string]$pasta) {
    New-Item -ItemType Directory -Force "$pasta\WEB-INF" | Out-Null
    Set-Content -Encoding ASCII "$pasta\WEB-INF\web.xml" '<web-app xmlns="https://jakarta.ee/xml/ns/jakartaee" version="6.0"/>'
}

# ---------------------------------------------------------------- chave AES-256
# A MESMA chave em todos os hosts: gere uma vez e copie config\chave.aes (pendrive). Nunca versione.
$CHAVE = "$RAIZ\config\chave.aes"
if (-not (Test-Path $CHAVE)) {
    if (-not $NovaChave) {
        throw "Falta config\chave.aes. Copie a chave dos outros hosts ou, no 1º host, rode: .\gerar_jars.ps1 -NovaChave"
    }
    $bytes = New-Object byte[] 32
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)   # CSPRNG do sistema
    [System.IO.File]::WriteAllText($CHAVE, [Convert]::ToBase64String($bytes) + "`n")
    Write-Host "Chave AES-256 gerada em $CHAVE"
}

# ---------------------------------------------------------------- pastas
foreach ($p in @("build\comum", "build\middleware", "build\desktop", "build\web", "build\figurinhas", "build\publicidade")) {
    if (Test-Path "$RAIZ\$p") { cmd /c rmdir /s /q "$RAIZ\$p" }
}
foreach ($p in @("build\comum", "build\middleware", "build\desktop", "build\web\WEB-INF\classes", "build\web\WEB-INF\lib",
                 "build\figurinhas", "build\publicidade", "dist")) {
    New-Item -ItemType Directory -Force "$RAIZ\$p" | Out-Null
}

# ---------------------------------------------------------------- 1) comum
Write-Host "[1/6] Módulo comum (protocolo JSON, AES-GCM, failover)"
$fontes = (Get-ChildItem -Recurse "$RAIZ\Chat_Comum\src" -Filter *.java).FullName
Compilar "$RAIZ\build\comum" $GSON $fontes

# ---------------------------------------------------------------- 2) middleware
Write-Host "[2/6] Middleware"
$fontes = (Get-ChildItem "$RAIZ\Chat_Middleware_Service\src\main\java" -Filter *.java).FullName
Compilar "$RAIZ\build\middleware" ("$RAIZ\build\comum" + $SEP + $GSON + $SEP + $MYSQL) $fontes
Copy-Item -Recurse -Force "$RAIZ\build\comum\*" "$RAIZ\build\middleware\"
Embutir "$RAIZ\build\middleware" @($GSON, $MYSQL)
Copy-Item -Recurse -Force "$RAIZ\Chat_Middleware_Service\src\main\resources\images" "$RAIZ\build\middleware\images"
Configurar "$RAIZ\build\middleware"
Executar $JAR @("--create", "--file", "$RAIZ\dist\middleware.jar", "--main-class", "Run", "-C", "$RAIZ\build\middleware", ".") "falha ao gerar middleware.jar"

# ---------------------------------------------------------------- 3) desktop
Write-Host "[3/6] Cliente desktop"
$fontes = (Get-ChildItem "$RAIZ\Chat_Cliente_Desktop\src" -Filter *.java).FullName
Compilar "$RAIZ\build\desktop" ("$RAIZ\build\comum" + $SEP + $GSON) $fontes
Copy-Item -Recurse -Force "$RAIZ\build\comum\*" "$RAIZ\build\desktop\"
Embutir "$RAIZ\build\desktop" @($GSON)
# Cópia local dos avatares/figurinhas: usada só se o servidor web estiver fora do ar.
New-Item -ItemType Directory -Force "$RAIZ\build\desktop\images" | Out-Null
Copy-Item "$RAIZ\Chat_Cliente_Desktop\src\images\*.png", "$RAIZ\Chat_Cliente_Web\src\main\webapp\images\*.png" "$RAIZ\build\desktop\images\"
Configurar "$RAIZ\build\desktop"
Executar $JAR @("--create", "--file", "$RAIZ\dist\client-desktop.jar", "--main-class", "Run", "-C", "$RAIZ\build\desktop", ".") "falha ao gerar client-desktop.jar"

# ---------------------------------------------------------------- 4) web
Write-Host "[4/6] Cliente web (WAR)"
if ($MODULOS) {
    Copy-Item -Recurse -Force "$RAIZ\Chat_Cliente_Web\src\main\webapp\*" "$RAIZ\build\web\"
    $fontes = (Get-ChildItem -Recurse "$RAIZ\Chat_Cliente_Web\src\main\java" -Filter *.java).FullName
    Compilar "$RAIZ\build\web\WEB-INF\classes" ("$RAIZ\build\comum" + $SEP + $GSON + $SEP + $MODULOS) $fontes
    Copy-Item -Recurse -Force "$RAIZ\build\comum\*" "$RAIZ\build\web\WEB-INF\classes\"
    Copy-Item $GSON "$RAIZ\build\web\WEB-INF\lib\"
    Configurar "$RAIZ\build\web\WEB-INF\classes"
    Executar $JAR @("--create", "--file", "$RAIZ\dist\chat.war", "-C", "$RAIZ\build\web", ".") "falha ao gerar chat.war"
} else {
    Write-Host "      (pulado: sem GlassFish neste host)"
}

# ---------------------------------------------------------------- 5) figurinhas
Write-Host "[5/6] Figurinhas (pasta única servida por HTTP aos três clientes)"
Copy-Item "$RAIZ\Chat_Cliente_Desktop\src\images\*.png", "$RAIZ\Chat_Cliente_Web\src\main\webapp\images\*.png" "$RAIZ\build\figurinhas\"
WebXmlVazio "$RAIZ\build\figurinhas"
Executar $JAR @("--create", "--file", "$RAIZ\dist\figurinhas.war", "-C", "$RAIZ\build\figurinhas", ".") "falha ao gerar figurinhas.war"

# ---------------------------------------------------------------- 6) publicidade
Write-Host "[6/6] Publicidade (GIFs gerados se ainda não existirem)"
if (-not (Test-Path "$RAIZ\Publicidade\*.gif")) {
    Executar $JAVA @("$RAIZ\scripts\GerarPublicidade.java", "$RAIZ\Publicidade") "falha ao gerar os GIFs de publicidade"
}
Copy-Item "$RAIZ\Publicidade\*" "$RAIZ\build\publicidade\"
WebXmlVazio "$RAIZ\build\publicidade"
Executar $JAR @("--create", "--file", "$RAIZ\dist\publicidade.war", "-C", "$RAIZ\build\publicidade", ".") "falha ao gerar publicidade.war"
Remove-Item -Force -ErrorAction SilentlyContinue "$RAIZ\build\fontes.txt"

# ---------------------------------------------------------------- atalhos .bat
# Todos entram na pasta bate-papo (pai de dist\): os caminhos de config\ e dados\ são relativos a ela.
$JAVAW = Join-Path $JDK "bin\javaw.exe"
$bats = [ordered]@{
    "Iniciar Middleware A.bat" = @"
@echo off
rem Middleware A (principal) com painel de controle e icone na bandeja. Console: acrescente --cli.
cd /d "%~dp0.."
start "Middleware A" "$JAVAW" -Dchat.config=config\middleware-a.properties -jar dist\middleware.jar %*
"@
    "Iniciar Middleware B.bat" = @"
@echo off
rem Middleware B (reserva) com painel de controle. Console: acrescente --cli.
cd /d "%~dp0.."
start "Middleware B" "$JAVAW" -Dchat.config=config\middleware-b.properties -jar dist\middleware.jar %*
"@
    "Iniciar Cliente Desktop.bat" = @"
@echo off
rem Cliente Java/Swing. Rode varias vezes para varias instancias.
cd /d "%~dp0.."
start "Bate-papo Desktop" "$JAVAW" -Dchat.config=config\chat.properties -jar dist\client-desktop.jar
"@
    "Iniciar Cliente Python.bat" = @"
@echo off
rem Cliente Python (PySide6). Na 1a vez: py -m venv .venv  e  .venv\Scripts\pip install -r Chat_Cliente_Python\requirements.txt
cd /d "%~dp0.."
set "PYTHONPATH=%CD%\Chat_Cliente_Python"
set "PY=py -3"
if exist ".venv\Scripts\pythonw.exe" set "PY=.venv\Scripts\pythonw.exe"
start "Bate-papo Python" %PY% -m chat_python
"@
    "Publicar Web (GlassFish).bat" = @"
@echo off
rem Publica /chat, /figurinhas e /publicidade no GlassFish. Defina GLASSFISH_HOME (pasta que contem bin\asadmin.bat).
cd /d "%~dp0.."
if "%GLASSFISH_HOME%"=="" set "GLASSFISH_HOME=$GLASSFISH"
set "ASADMIN=%GLASSFISH_HOME%\bin\asadmin.bat"
if not exist "%ASADMIN%" set "ASADMIN=%GLASSFISH_HOME%\glassfish8\bin\asadmin.bat"
call "%ASADMIN%" start-domain domain1
call "%ASADMIN%" deploy --force=true --name figurinhas --contextroot /figurinhas "%CD%\build\figurinhas"
call "%ASADMIN%" deploy --force=true --name publicidade --contextroot /publicidade "%CD%\build\publicidade"
call "%ASADMIN%" deploy --force=true --name Chat_Cliente_Web-1.0-SNAPSHOT --contextroot /chat "%CD%\dist\chat.war"
start "" "https://localhost:8181/chat/"
"@
    "Iniciar Bancos (Docker).bat" = @"
@echo off
rem MySQL A (porta 3306) e B (porta 3307) no Docker Desktop, com o schema de sql\schema.sql.
rem Em hosts separados, rode so a linha do banco daquele host. Com MySQL instalado: execute sql\schema.sql nele.
cd /d "%~dp0.."
docker start chat-db-a 2>nul || docker run -d --name chat-db-a -p 3306:3306 -e MYSQL_ROOT_PASSWORD=root_sd_2026 -e MYSQL_DATABASE=chat_sd -e MYSQL_USER=chat -e MYSQL_PASSWORD=chat_sd_2026 -v "%CD%\sql\schema.sql:/docker-entrypoint-initdb.d/01-schema.sql:ro" mysql:8.4 --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci
docker start chat-db-b 2>nul || docker run -d --name chat-db-b -p 3307:3306 -e MYSQL_ROOT_PASSWORD=root_sd_2026 -e MYSQL_DATABASE=chat_sd -e MYSQL_USER=chat -e MYSQL_PASSWORD=chat_sd_2026 -v "%CD%\sql\schema.sql:/docker-entrypoint-initdb.d/01-schema.sql:ro" mysql:8.4 --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci
docker ps --filter name=chat-db
pause
"@
}
foreach ($nome in $bats.Keys) {
    # .bat em ASCII com CRLF (o cmd.exe não lê UTF-8 sem BOM de forma confiável)
    $texto = ($bats[$nome] -replace "`r?`n", "`r`n") + "`r`n"
    [System.IO.File]::WriteAllText("$RAIZ\dist\$nome", $texto, [System.Text.Encoding]::ASCII)
}

Write-Host "OK: dist\middleware.jar, dist\client-desktop.jar, dist\*.war e os atalhos .bat em $RAIZ\dist"
