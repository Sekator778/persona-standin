# Persona Stand-In

An AI stand-in for your Telegram account with persona-aware replies and news intelligence.

## Table of contents

- Overview
- What it is (and what it is not)
- Features
- Architecture
- Project structure
- Project identity
- Getting started
- Usage
- Development
- Configuration
- Security
- Roadmap
- Contributing
- Support
- License

## Overview

Persona Stand-In is a self-hosted Telegram userbot that can act as you in selected chats when you are busy. It connects as a real Telegram user account via TDLib (TDLight), stores chat history and configuration in PostgreSQL, and generates persona-consistent replies using an LLM.

In addition to replying, the project can build "news intelligence" from your Telegram universe: by syncing message history and optionally scanning channels by keywords, it can surface relevant updates and use them as extra context for higher-quality responses.

## What it is (and what it is not)

- It is a userbot: it logs into Telegram as a user account through TDLib.
- It is not a Telegram Bot API bot.
- It is meant to be self-hosted and configured per chat, with explicit opt-in rules (triggers, rate limits, topic restrictions).

## Features

- Persona-driven replies: templates + persona files + style controls (language, tone, verbosity).
- Per-chat safety rails: triggers, rate limits, topic restrictions, and "pending response" logic.
- Message history sync: sync jobs + auto-sync to keep local context up to date.
- News/knowledge augmentation:
  - optional keyword-based Telegram scanning (`Telegram_scaner/`) into PostgreSQL
  - optional web search decisions and query extraction (per-chat config)
- Admin REST API (guarded by `APP_HTTP_ENABLED`), plus a small admin UI in `frontend/`.
- Reactive pipeline (Reactor) + Kafka-based async processing.
- Multi-instance support via `bot.instance-id` (multiple Telegram accounts can share one database safely).

## Architecture

- Telegram: TDLib/TDLight client receives updates and can send messages as the logged-in user.
- Kafka: decouples ingestion/processing/reply pipelines.
- PostgreSQL + Liquibase: stores synced history, configs, templates, triggers, and processing state.
- LLM layer: DeepSeek/OpenAI (via `openai-java`) with orchestration around prompt building and post-processing.
- Admin UI: `frontend/` calls backend endpoints when HTTP is enabled.

## Project structure

- `src/`: Spring Boot backend (REST API, orchestration, persistence).
- `frontend/`: Admin UI that calls backend endpoints.
- `Telegram_scaner/`: Python (Telethon) keyword scanner that writes to PostgreSQL.
- `scripts/`: Helper scripts for local runs.
- `tdlib_db/`, `tdlib_files/`, `tdlib-sessions/`: Runtime state and session data (do not commit).

## Project identity

- Maven coordinates: `io.github.sekator778:persona-standin`
- Java root package: `io.github.sekator778.personastandin`

## Getting started

### Requirements

- macOS/Linux/Windows (Java 21 + Docker supported)
- Java 21
- Maven
- PostgreSQL + Kafka
- Telegram API credentials from `https://my.telegram.org/apps`
- An LLM API key (DeepSeek and/or OpenAI)
- Node.js + npm (for `frontend/`)
- Docker (optional, for `Telegram_scaner/`)

### Configure

- Copy `.env.example` to `.env` and fill in backend variables (see `src/main/resources/application.yml`).
- If you use the Python scanner, copy `Telegram_scaner/.env.example` to `Telegram_scaner/.env` (see `Telegram_scaner/config.py` for required variables).
- Ensure TDLight native classifier matches your OS (`pom.xml` property `tdlight.native.classifier`).

### Run backend

Build:

```bash
mvn clean package
```

Run:

```bash
./scripts/start-app.sh
```

Or:

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

Default port is `8099`.

### Admin API

Enable HTTP endpoints via `APP_HTTP_ENABLED=true` to serve the admin API used by `frontend/`.

### Run admin UI (optional)

```bash
cd frontend
npm ci
npm run dev
```

### Telegram keyword scanner (optional)

The `Telegram_scaner/` folder contains a Telethon-based scanner that can collect messages for configured keywords and write them into PostgreSQL. It is designed to run as a separate tool/container.

Required variables include `API_ID`, `API_HASH`, `KEYWORDS`, and the `PG_*` settings used by `Telegram_scaner/config.py`.

Docker run:

```bash
cd Telegram_scaner
docker compose run --rm scanner
```

Local run:

```bash
cd Telegram_scaner
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
python app.py
```

## Usage

Example admin API call (requires `APP_HTTP_ENABLED=true`):

```bash
curl -s http://localhost:8099/api/admin/config/channels/overview
```

## Development

- Backend tests: `mvn test`
- Smoke check: `mvn -q test`
- Backend run: `mvn spring-boot:run -Dspring-boot.run.profiles=dev`
- Frontend dev: `cd frontend && npm ci && npm run dev`

## Configuration

Core env vars (see `src/main/resources/application.yml`):

- `TELEGRAM_API_ID`, `TELEGRAM_API_HASH`, `TELEGRAM_PHONE_NUMBER`
- `DEEPSEEK_API_KEY` and/or `OPENAI_API_KEY`
- `DATABASE_HOST`, `DATABASE_PORT`, `DATABASE_NAME`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`
- `KAFKA_BOOTSTRAP_SERVERS`
- `BOT_INSTANCE_ID` (recommended when running multiple accounts)
- `APP_HTTP_ENABLED` (exposes admin API for `frontend/`)

## Security

- Do not commit secrets, session files, or production data.
- Store credentials in environment variables or external secret managers.
- If you discover a security issue, please use GitHub Security Advisories or contact the maintainers privately.

## Roadmap

- Expand admin UI coverage for all configuration endpoints.
- Add a lightweight deployment guide (Docker Compose for Postgres + Kafka).
- Document the Python scanner data flow and tuning tips.

## Contributing

Issues and pull requests are welcome.

- Fork the repo and create a feature branch.
- Keep changes focused and add tests when possible.
- Run backend checks with `mvn test` and frontend checks with your usual npm scripts.

## Support

- Use GitHub Issues for bugs and feature requests.
- For questions, open a Discussion if enabled.

## License

MIT. See `LICENSE`.
