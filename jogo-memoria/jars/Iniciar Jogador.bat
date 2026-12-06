@echo off
rem Jogador em outro host: sobe o gateway web local ligado ao servidor RMI e abre o navegador.
rem Uso: "Iniciar Jogador.bat" IP_DO_SERVIDOR [IP_DESTA_MAQUINA]
rem Se a porta 8080 estiver ocupada, o jogo usa a 8090: veja o endereco na janela do gateway.
cd /d "%~dp0"
rem Procura o Java: instalacao padrao do JDK 21, depois JAVA_HOME (com ou sem \bin), depois o PATH.
set "JDKBIN="
if exist "C:\Program Files\Java\jdk-21\bin\java.exe" set "JDKBIN=C:\Program Files\Java\jdk-21\bin\"
if not defined JDKBIN if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JDKBIN=%JAVA_HOME%\bin\"
if not defined JDKBIN if defined JAVA_HOME if exist "%JAVA_HOME%\java.exe" set "JDKBIN=%JAVA_HOME%\"
set "SERVIDOR=%~1"
if "%SERVIDOR%"=="" set /p SERVIDOR=IP do servidor: 
set "MEUIP="
if not "%~2"=="" set "MEUIP=--ip %~2"
start "Gateway - Jogo da Memoria" "%JDKBIN%java.exe" -jar "%~dp0memoria-rmi.jar" gateway --server %SERVIDOR% %MEUIP%
timeout /t 3 /nobreak >nul
start "" "http://localhost:8080"
