@echo off
rem CI 수정 루프 웹훅 수신기 + ngrok 터널 실행 (cmd에서 바로 실행용)
chcp 65001 >nul
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-webhook.ps1"
