# Gera o JAR executável do jogo e os .bat de inicialização, sem abrir a IDE (mesmo esquema da disciplina).
# Rodar no PowerShell, dentro da pasta do projeto:   powershell -ExecutionPolicy Bypass -File .\gerar_jars.ps1
# Saída: pasta jars\  (memoria-rmi.jar + Iniciar Servidor.bat, Iniciar Jogador.bat, Iniciar Tudo.bat)

$ErrorActionPreference = "Stop"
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
