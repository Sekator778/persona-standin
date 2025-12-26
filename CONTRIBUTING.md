# Contributing

Thanks for your interest in contributing.

## Quick start

1. Fork the repo and create a feature branch.
2. Install requirements:
   - Java 21 + Maven
   - Node.js + npm (for `frontend/`)
3. Configure env vars (see `.env.example` and `Telegram_scaner/.env.example`).

## Development

- Backend:
  - Build: `mvn clean package`
  - Tests: `mvn test`
- Frontend:
  - `cd frontend && npm ci && npm run dev`
- Python scanner (optional):
  - `cd Telegram_scaner && pip install -r requirements.txt && python app.py`

## Pull requests

- Keep changes focused and documented.
- Update or add tests when possible.
- Make sure the project builds before submitting.
- Use feature branches; avoid direct pushes to `main`.
- Prefer at least one review before merge.

## Code style

- Prefer clear, explicit names.
- Avoid committing secrets, tokens, or session files.
