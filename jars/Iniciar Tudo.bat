@echo off
rem Servidor + gateway neste host (console) e abre o jogo no navegador.
cd /d "%~dp0"
start "Servidor - Jogo da Memoria" "C:\Program Files\Java\jdk-21\bin\java.exe" -jar "%~dp0memoria-rmi.jar" all
timeout /t 4 /nobreak >nul
start "" "http://localhost:8080"
