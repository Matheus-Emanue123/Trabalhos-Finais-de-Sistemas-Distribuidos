@echo off
rem Jogador em outro host: sobe o gateway web local ligado ao servidor RMI e abre o navegador.
rem Uso: "Iniciar Jogador.bat" IP_DO_SERVIDOR [IP_DESTA_MAQUINA]
cd /d "%~dp0"
set "SERVIDOR=%~1"
if "%SERVIDOR%"=="" set /p SERVIDOR=IP do servidor: 
set "MEUIP="
if not "%~2"=="" set "MEUIP=--ip %~2"
start "Gateway - Jogo da Memoria" "C:\Program Files\Java\jdk-21\bin\java.exe" -jar "%~dp0memoria-rmi.jar" gateway --server %SERVIDOR% %MEUIP%
timeout /t 3 /nobreak >nul
start "" "http://localhost:8080"
