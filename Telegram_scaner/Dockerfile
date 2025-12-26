# Dockerfile
FROM python:3.11-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

RUN apt-get update && apt-get install -y --no-install-recommends tzdata \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

# IMPORTANT: copy all pipeline scripts, including seed_joined.py
COPY config.py db.py extract.py rank.py app.py joiner.py discover.py report.py notify.py mute_all.py seed_joined.py .

RUN mkdir -p /app/data /app/logs && useradd -m appuser && chown -R appuser:appuser /app
USER appuser

CMD ["python", "app.py"]
