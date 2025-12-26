import os, re

API_ID        = int(os.getenv("API_ID"))
API_HASH      = os.getenv("API_HASH")
SESSION_NAME  = os.getenv("SESSION_NAME", "tgscan")
SESSION_DIR   = os.getenv("SESSION_DIR", "/app/data")

PG_HOST       = os.getenv("PG_HOST", "db")
PG_PORT       = int(os.getenv("PG_PORT", "5432"))
PG_DATABASE   = os.getenv("PG_DATABASE", "tg")
PG_USER       = os.getenv("PG_USER", "postgres")
PG_PASSWORD   = os.getenv("PG_PASSWORD", "")
PG_DSN        = f"postgresql://{PG_USER}:{PG_PASSWORD}@{PG_HOST}:{PG_PORT}/{PG_DATABASE}"

LOG_DIR       = os.getenv("LOG_DIR", "/app/logs")

KEYWORDS      = [k.strip() for k in os.getenv("KEYWORDS","").split(",") if k.strip()]
SEARCH_LIMIT  = int(os.getenv("SEARCH_LIMIT", "400"))
SCAN_LIMIT    = int(os.getenv("SCAN_LIMIT", "250"))

JOIN_BATCH_LIMIT   = int(os.getenv("JOIN_BATCH_LIMIT", "100"))
JOIN_SLEEP_SECONDS = float(os.getenv("JOIN_SLEEP_SECONDS", "2.5"))

MIN_SUBSCRIBERS = int(os.getenv("MIN_SUBSCRIBERS", "500"))

INVITE_RE = re.compile(r'(?:https?://)?t\.me/(?:\+|joinchat/)([A-Za-z0-9_-]+)', re.I)
LINK_USER_RE = re.compile(r'(?:https?://)?t\.me/([A-Za-z0-9_]{4,})\b', re.I)
AT_RE        = re.compile(r'@([A-Za-z0-9_]{4,})\b', re.I)
