@echo off
rem Abre o PAINEL do servidor (middleware RMI). Marque "Gateway web neste host" para jogar desta maquina tambem.
cd /d "%~dp0"
rem Procura o Java: instalacao padrao do JDK 21, depois JAVA_HOME (com ou sem \bin), depois o PATH.
set "JDKBIN="
if exist "C:\Program Files\Java\jdk-21\bin\java.exe" set "JDKBIN=C:\Program Files\Java\jdk-21\bin\"
if not defined JDKBIN if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JDKBIN=%JAVA_HOME%\bin\"
if not defined JDKBIN if defined JAVA_HOME if exist "%JAVA_HOME%\java.exe" set "JDKBIN=%JAVA_HOME%\"
start "" "%JDKBIN%javaw.exe" -jar "%~dp0memoria-rmi.jar"
