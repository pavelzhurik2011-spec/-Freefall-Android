# ChatGPT / Codex bridge для FreeFall Android

Мост использует уже выполненный вход в Codex CLI через ChatGPT. API-ключ OpenAI не нужен.

## Настройка в Termux

1. Проверь вход:
   `codex login status`
2. Установи Python, если его нет:
   `pkg install python -y`
3. Скачай `codex_bridge.py` из этой папки репозитория в Termux.
4. Запусти:
   `python codex_bridge.py`
5. Не закрывай Termux во время работы FreeFall.

Мост слушает только локальный адрес `127.0.0.1:8765`, не публикует порт в интернет. Он принимает скриншот и текст экрана, передаёт их Codex CLI и возвращает JSON-команды приложению.

## В приложении

Выбери провайдера **ChatGPT (Codex через Termux)**. API Key оставь пустым. Модель — `default`.

## Важно

Это экспериментальный мост через `codex exec`, а не полный перенос оригинального FreeFall app-server. Используется read-only sandbox. Если твоя сборка Codex CLI не поддерживает один из параметров запуска, пришли текст ошибки без личных данных.
