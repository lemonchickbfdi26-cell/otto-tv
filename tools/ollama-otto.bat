@echo off
chcp 65001 >nul
title Мозг для Отто
echo.
echo   (R1) otto - свой ИИ на ноутбуке
echo   Нужен установленный Ollama: https://ollama.com/download
echo.
where ollama >nul 2>nul || (echo Ollama не найден. Установи его и запусти этот файл снова. & pause & exit /b)
setx OLLAMA_HOST 0.0.0.0 >nul
setx OLLAMA_CONTEXT_LENGTH 8192 >nul
set OLLAMA_HOST=0.0.0.0
set OLLAMA_CONTEXT_LENGTH=8192
echo Скачиваю модель qwen3.5:4b (около 3.4 ГБ, один раз)...
ollama pull qwen3.5:4b
echo.
echo Закрываю старый Ollama, если он запущен, и запускаю заново для домашней сети...
taskkill /f /im "ollama app.exe" >nul 2>nul
taskkill /f /im ollama.exe >nul 2>nul
start "" /min ollama serve
timeout /t 3 >nul
echo.
echo ===== Впиши в Отто (панель - "Свой ИИ") одну из строк: =====
for /f "tokens=2 delims=:" %%a in ('ipconfig ^| findstr /c:"IPv4"') do (
  for /f "tokens=* delims= " %%b in ("%%a") do echo   %%b:11434 qwen3.5:4b
)
echo ============================================================
echo Ноутбук и планшет должны быть в одной сети Wi-Fi.
echo Если Windows спросит про брандмауэр - нажми "Разрешить".
echo Это окно можно закрыть - Ollama продолжит работать.
pause
