@echo off
@chcp 65001 >nul
setlocal
set "SCRIPT_DIR=%~dp0"
set "SCRIPT_DIR=%SCRIPT_DIR:~0,-1%"

set "PROJECT_ROOT=%SCRIPT_DIR%"
if exist "%SCRIPT_DIR%\src\main.py" (
    set "PROJECT_ROOT=%SCRIPT_DIR%"
) else if exist "%SCRIPT_DIR%\..\..\src\main.py" (
    set "PROJECT_ROOT=%SCRIPT_DIR%\..\.."
)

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