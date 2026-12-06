# Gera o JAR executável do jogo e os .bat de inicialização, sem abrir a IDE (mesmo esquema da disciplina).
# Rodar no PowerShell, dentro da pasta do projeto:   powershell -ExecutionPolicy Bypass -File .\gerar_jars.ps1
# Saída: pasta jars\  (memoria-rmi.jar + Iniciar Servidor.bat, Iniciar Jogador.bat, Iniciar Tudo.bat)

$ErrorActionPreference = "Stop"
$JDK = "C:\Program Files\Java\jdk-21"
if (-not (Test-Path "$JDK\bin\javac.exe")) { $JDK = $env:JAVA_HOME }
$RAIZ = $PSScriptRoot
$BUILD = "$RAIZ\jars\build"
if (Test-Path $BUILD) { cmd /c rmdir /s /q "$BUILD" }
New-Item -ItemType Directory -Force "$BUILD\classes" | Out-Null

# 1) compila o código (Java 21: virtual threads)
Write-Host "== compilando"
$fontes = (Get-ChildItem -Recurse "$RAIZ\src\main\java" -Filter *.java).FullName
& "$JDK\bin\javac" --release 21 -encoding UTF-8 -nowarn -d "$BUILD\classes" $fontes
if ($LASTEXITCODE -ne 0) { throw "falha ao compilar" }

# 2) copia a interface web (HTML, CSS, JS, cartas) para dentro do JAR
Copy-Item -Recurse -Force "$RAIZ\web" "$BUILD\classes\web"

# 3) empacota com a classe principal no manifesto
Write-Host "== empacotando"
& "$JDK\bin\jar" --create --file "$RAIZ\jars\memoria-rmi.jar" --main-class br.ufci.memoria.Main -C "$BUILD\classes" .
if ($LASTEXITCODE -ne 0) { throw "falha ao gerar o JAR" }
cmd /c rmdir /s /q "$BUILD"

Write-Host "OK: $RAIZ\jars\memoria-rmi.jar"
