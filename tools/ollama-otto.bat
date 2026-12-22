@echo off
chcp 65001 >nul
title Мозг для Отто
rem === Куда класть модели. Поменяй букву диска, если нужно ===
set MODELS=F:\ollama\models
echo.
echo   (R1) otto - свой ИИ на ноутбуке
echo   Нужен установленный Ollama: https://ollama.com/download
echo   Модели будут лежать в %MODELS%
echo.
where ollama >nul 2>nul || (echo Ollama не найден. Установи его и запусти этот файл снова. & pause & exit /b)
echo Останавливаю Ollama, чтобы переложить модели...
taskkill /f /im "ollama app.exe" >nul 2>nul
taskkill /f /im ollama.exe >nul 2>nul
timeout /t 2 >nul
if not exist "%MODELS%" mkdir "%MODELS%"
if exist "%USERPROFILE%\.ollama\models\blobs" (
  echo Переношу уже скачанное с диска C в %MODELS% ...
  robocopy "%USERPROFILE%\.ollama\models" "%MODELS%" /E /MOVE /NFL /NDL /NJH /NJS >nul
)
setx OLLAMA_MODELS "%MODELS%" >nul
setx OLLAMA_HOST 0.0.0.0 >nul
setx OLLAMA_CONTEXT_LENGTH 8192 >nul
set OLLAMA_MODELS=%MODELS%
set OLLAMA_HOST=0.0.0.0
set OLLAMA_CONTEXT_LENGTH=8192
rem Запускаем Ollama без окна консоли: если кликнуть в консоль, Windows ставит её на паузу и мозг Отто зависает
if exist "%LOCALAPPDATA%\Programs\Ollama\ollama app.exe" (
  start "" "%LOCALAPPDATA%\Programs\Ollama\ollama app.exe"
) else (
  start "" /min ollama serve
)
timeout /t 3 >nul
echo Скачиваю модель qwen2.5:7b (около 4.7 ГБ, один раз; недокачанное продолжится)...
ollama pull qwen2.5:7b
echo.
echo ===== Впиши в Отто (панель - "Свой ИИ") одну из строк: =====
for /f "tokens=2 delims=:" %%a in ('ipconfig ^| findstr /c:"IPv4"') do (
  for /f "tokens=* delims= " %%b in ("%%a") do echo   %%b:11434 qwen2.5:7b
)
echo ============================================================
echo Ноутбук и планшет должны быть в одной сети Wi-Fi.
echo Если Windows спросит про брандмауэр - нажми "Разрешить".
echo Это окно можно закрыть - Ollama работает в фоне (значок ламы у часов).
pause
