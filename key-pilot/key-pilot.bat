@echo off
:: key-pilot.bat - Entry point for key-pilot RSA key management tool
set "SCRIPT_DIR=%~dp0"
set "SCRIPT_DIR=%SCRIPT_DIR:~0,-1%"
set "PROJECT_ROOT=%SCRIPT_DIR%"

:: Set Python path
if not defined PYTHONPATH (
    set "PYTHONPATH=%SCRIPT_DIR%\src"
)

:: Check for venv python
set "VENV_DIR=%PROJECT_ROOT%\.venv"
if not exist "%VENV_DIR%\Scripts\python.exe" (
    echo [key-pilot] Initializing dedicated virtual environment...
    python -m venv "%VENV_DIR%"
)

set "PYTHON_EXE=%VENV_DIR%\Scripts\python.exe"

set "PYTHONPATH=%PROJECT_ROOT%\src;%VENV_DIR%\Lib\site-packages"
set "PYTHONIOENCODING=utf-8"

"%PYTHON_EXE%" "%PROJECT_ROOT%\src\main.py" %*
exit /b %ERRORLEVEL%