@echo off
chcp 65001 >nul
setlocal enabledelayedexpansion
cd /d "%~dp0"
rem TOMA Side - live call. Double-click only. Arabic comes from Python.
set "PY="
if exist "%~dp0.toma_venv\Scripts\python.exe" set "PY=%~dp0.toma_venv\Scripts\python.exe"
if not defined PY if exist "C:\Users\M\Desktop\toma_memory\.toma_venv\Scripts\python.exe" set "PY=C:\Users\M\Desktop\toma_memory\.toma_venv\Scripts\python.exe"
if not defined PY (
  where py >nul 2>nul
  if not errorlevel 1 set "PY=py"
)
if not defined PY (
  where python >nul 2>nul
  if not errorlevel 1 set "PY=python"
)
if not defined PY (
  echo Python not found. Run setup.bat in the TOMA folder first.
  echo.
  pause
  exit /b 1
)
echo Interpreter: %PY%
"%PY%" toma_side_live_call.py
echo.
pause
