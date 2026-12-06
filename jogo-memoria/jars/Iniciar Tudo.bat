@echo off
rem Servidor + gateway neste host (console) e abre o jogo no navegador.
rem Se a porta 8080 estiver ocupada, o jogo usa a 8090: veja o endereco na janela do servidor.
cd /d "%~dp0"
rem Procura o Java: instalacao padrao do JDK 21, depois JAVA_HOME (com ou sem \bin), depois o PATH.
set "JDKBIN="
if exist "C:\Program Files\Java\jdk-21\bin\java.exe" set "JDKBIN=C:\Program Files\Java\jdk-21\bin\"
if not defined JDKBIN if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JDKBIN=%JAVA_HOME%\bin\"
if not defined JDKBIN if defined JAVA_HOME if exist "%JAVA_HOME%\java.exe" set "JDKBIN=%JAVA_HOME%\"
start "Servidor - Jogo da Memoria" "%JDKBIN%java.exe" -jar "%~dp0memoria-rmi.jar" all
timeout /t 4 /nobreak >nul
start "" "http://localhost:8080"
