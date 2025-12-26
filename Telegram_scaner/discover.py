# discover.py
import os
import asyncio
import logging
import sys

from telethon import TelegramClient
from telethon.errors import UsernameNotOccupiedError, FloodWaitError
from telethon.tl.types import Channel, Chat

from config import API_ID, API_HASH, SESSION_NAME, SESSION_DIR, PG_DSN, SEARCH_LIMIT
from db import get_conn, upsert_channel
from extract import extract_links_and_mentions

# --- logging ---
os.makedirs(SESSION_DIR, exist_ok=True)
LOG_DIR = os.getenv("LOG_DIR", "/app/logs"); os.makedirs(LOG_DIR, exist_ok=True)
logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    handlers=[logging.FileHandler(os.path.join(LOG_DIR, "discover.log"), encoding="utf-8"),
              logging.StreamHandler(sys.stdout)],
)
log = logging.getLogger("discover")

SESSION_PATH = os.path.join(SESSION_DIR, f"{SESSION_NAME}.session")

def fetch_batch(cur, limit=SEARCH_LIMIT):
    cur.execute("""
        SELECT id, candidate
        FROM channel_candidates
        WHERE processed = FALSE
        ORDER BY id ASC
        LIMIT %s;
    """, (limit,))
    return cur.fetchall()

def mark_processed(cur, cand_id, note=None):
    cur.execute("""
        UPDATE channel_candidates
        SET processed = TRUE,
            note = COALESCE(note, '') || CASE WHEN %s IS NOT NULL THEN ('; '||%s) ELSE '' END
        WHERE id = %s;
    """, (note, note, cand_id))

async def main():
    # Telegram client (must be a user session).
    client = TelegramClient(SESSION_PATH, API_ID, API_HASH)
    await client.connect()
    if not await client.is_user_authorized():
        log.error("Authorized user session required. Run: docker compose run --rm -it -v %%cd%%\\data:/app/data scanner")
        await client.disconnect()
        return

    # DB + migrations
    conn = get_conn(PG_DSN)
    if os.getenv("SKIP_MIGRATIONS"):
        log.warning("SKIP_MIGRATIONS is no longer used - schema is managed by Liquibase.")

    processed = ok = fail = 0

    with conn:
        with conn.cursor() as cur:
            batch = fetch_batch(cur, limit=SEARCH_LIMIT)
            if not batch:
                log.info("Queue is empty.")
                await client.disconnect()
                return

            for row in batch:
                cand_id, candidate = row
                candidate = (candidate or "").strip()
                if not candidate:
                    mark_processed(cur, cand_id, "empty")
                    processed += 1
                    continue

                try:
                    # Support @username, plain username, and t.me links (extract_* just in case).
                    if candidate.startswith("http"):
                        users, invites = extract_links_and_mentions(candidate)
                        # Prefer username
                        username = users[0] if users else None
                        if username:
                            candidate = username
                        elif invites:
                            # Private invites are handled by joiner; skip here.
                            mark_processed(cur, cand_id, "invite_skipped")
                            processed += 1
                            continue

                    uname = candidate.lstrip("@")
                    ent = await client.get_entity(uname)

                    if isinstance(ent, (Channel, Chat)):
                        # Extract fields as safely as possible.
                        ch_id = getattr(ent, "id", None)
                        username = getattr(ent, "username", None)
                        title = getattr(ent, "title", None) or getattr(ent, "first_name", None)
                        about = None
                        try:
                            full = await client.get_entity(ent)
                            about = getattr(full, "about", None)
                        except Exception:
                            pass

                        # Subscribers are not always available; keep None.
                        upsert_channel(cur, ch_id, username, title, about, None, 0.0, None, None)
                        mark_processed(cur, cand_id, "ok")
                        ok += 1
                    else:
                        mark_processed(cur, cand_id, "not_channel")
                        fail += 1

                except UsernameNotOccupiedError:
                    mark_processed(cur, cand_id, "username_not_found")
                    fail += 1
                except FloodWaitError as e:
                    mark_processed(cur, cand_id, f"flood_wait_{e.seconds}s")
                    fail += 1
                    log.warning("Flood wait %ss - stopping discover for this batch.", e.seconds)
                    break
                except Exception as ex:
                    mark_processed(cur, cand_id, f"unexpected:{type(ex).__name__}")
                    fail += 1
                    log.exception("Error on %r: %s", candidate, ex)

                processed += 1

    log.info("discover done: processed=%d ok=%d fail=%d", processed, ok, fail)
    await client.disconnect()

if __name__ == "__main__":
    asyncio.run(main())
