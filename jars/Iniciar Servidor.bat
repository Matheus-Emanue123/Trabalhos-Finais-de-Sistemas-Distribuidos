@echo off
rem Abre o PAINEL do servidor (middleware RMI). Marque "Gateway web neste host" para jogar desta maquina tambem.
cd /d "%~dp0"
start "" "C:\Program Files\Java\jdk-21\bin\javaw.exe" -jar "%~dp0memoria-rmi.jar"
