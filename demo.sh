#!/usr/bin/env bash
# Учебный стенд со своим томом, портами и настройками.
set -euo pipefail
cd "$(dirname "$0")"
unset POSTGRES_PASSWORD BOT_SERVICE_TOKEN BOT_TOKEN COMPOSE_PROFILES
export BACKEND_PROFILE=demo POSTGRES_DB=bookthemall_demo POSTGRES_USER=bookthemall
export APP_TIME_ZONE=Europe/Moscow POSTGRES_PORT=55438 BACKEND_PORT=18088
compose=(docker compose -f compose.yaml -p bookthemall-practice --env-file .env.practice)

case "${1:-start}" in
  stop)
    [[ -f .env.practice ]] && "${compose[@]}" --profile telegram stop
    exit 0 ;;
  start) ;;
  *) echo 'Используйте ./demo.sh или ./demo.sh stop' >&2; exit 1 ;;
esac

read -rs -p 'Токен тестового бота (Enter для запуска без Telegram): ' token
echo
if [[ -n "$token" && ! "$token" =~ ^[0-9]+:[A-Za-z0-9_-]+$ ]]; then
  echo 'Проверьте формат токена от BotFather.' >&2
  exit 1
fi

if [[ ! -e .env.practice ]]; then
  umask 077
  password=$(openssl rand -hex 24)
  secret=$(openssl rand -hex 32)
  (set -C; printf 'POSTGRES_PASSWORD=%s\nBOT_SERVICE_TOKEN=%s\n' "$password" "$secret" > .env.practice)
fi

if [[ -n "$token" ]]; then
  BOT_TOKEN="$token" "${compose[@]}" --profile telegram up -d --build --wait
  echo 'Откройте личный чат с ботом и отправьте /start.'
else
  "${compose[@]}" --profile telegram stop bot
  "${compose[@]}" up -d --build --wait db backend
  echo 'Сервер запущен без Telegram. Проверка: http://127.0.0.1:18088/api/v1/health'
fi
