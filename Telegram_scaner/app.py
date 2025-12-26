import os
import sys
import asyncio
import re
import logging
from datetime import datetime, timedelta, timezone

from telethon import TelegramClient, functions
from telethon.errors import SessionPasswordNeededError, PhoneCodeInvalidError, FloodWaitError

from config import *  # API_ID, API_HASH, SESSION_NAME, SESSION_DIR, LOG_DIR, KEYWORDS, SEARCH_LIMIT, SCAN_LIMIT, PG_DSN
from db import (
    get_conn,
    upsert_channel,
    insert_message,
    enqueue_candidate,
    refresh_all,
)
from extract import extract_links_and_mentions, content_hash
from rank import importance

# ---------- FS & logging (forced) ----------
os.makedirs(SESSION_DIR, exist_ok=True)
os.makedirs(LOG_DIR, exist_ok=True)
SESSION_PATH = os.path.join(SESSION_DIR, f"{SESSION_NAME}.session")

# Create the log file early so it exists even on early exit.
with open(os.path.join(LOG_DIR, "scan.log"), "a", encoding="utf-8") as _f:
    _f.write("BOOT\n")

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    handlers=[
        logging.FileHandler(os.path.join(LOG_DIR, "scan.log"), encoding="utf-8"),
        logging.StreamHandler(sys.stdout),
    ],
    force=True,  # override any existing logger configs
)
log = logging.getLogger("scanner")
log.info("logger configured")

# ---------- helpers ----------
async def authorize(client: TelegramClient) -> bool:
    await client.connect()
    if await client.is_user_authorized():
        return True

    # Without TTY and no ready session, exit cleanly with a log message.
    if not sys.stdin.isatty() and not os.path.exists(SESSION_PATH):
        log.error('No TTY and no session. Run: docker compose run --rm -it -v "%%cd%%\\data:/app/data" scanner')
        return False

    # Interactive authorization (when run with -it).
    await client.start()
    return True


async def main():
    # Basic env validation.
    if not API_ID or not API_HASH:
        raise SystemExit("API_ID/API_HASH are not set in .env")
    if not KEYWORDS:
        raise SystemExit("KEYWORDS is empty")

    client = None
    conn = None
    try:
        # --- Telegram ---
        log.info("init: creating client & authorizing…")
        client = TelegramClient(SESSION_PATH, API_ID, API_HASH)
        if not await authorize(client):
            log.error("init: telegram authorization failed or skipped (no TTY session).")
            return
        log.info("init: telegram authorized")

        # --- DB + migrations ---
        log.info("init: connecting to DB…")
        conn = get_conn(PG_DSN)
        log.info("init: DB connected")

        if os.getenv("SKIP_MIGRATIONS"):
            log.warning("init: SKIP_MIGRATIONS env is deprecated; schema should be provisioned by Liquibase.")
        log.info("init: assuming schema prepared by Liquibase migrations.")

        # --- scan ---
        log.info("scan: starting (keywords=%s)", ", ".join(KEYWORDS))
        candidates = {}
        for q in KEYWORDS:
            try:
                res = await client(functions.contacts.SearchRequest(q=q, limit=SEARCH_LIMIT))
            except FloodWaitError as e:
                log.warning("scan: FloodWait %ss on query '%s' — breaking search loop", e.seconds, q)
                break
            except Exception as e:
                log.exception("scan: search failed for '%s': %s", q, e)
                continue

            for chat in res.chats:
                if getattr(chat, "broadcast", False) or getattr(chat, "megagroup", False):
                    candidates[chat.id] = chat

        log.info("scan: candidates found: %d", len(candidates))

        inserted_channels = 0
        inserted_msgs = 0

        with conn:
            with conn.cursor() as cur:
                for chat in candidates.values():
                    try:
                        full = await client.get_entity(chat)
                    except Exception:
                        full = chat

                    subs_hint = (
                        getattr(full, "participants_count", None)
                        or getattr(full, "participants", None)
                        or getattr(chat, "participants_count", None)
                        or getattr(chat, "participants", None)
                    )
                    if subs_hint is not None and subs_hint < MIN_SUBSCRIBERS:
                        log.debug(
                            "scan: skipping %s (%s subscribers < threshold %s)",
                            getattr(full, "username", None) or full.id,
                            subs_hint,
                            MIN_SUBSCRIBERS,
                        )
                        continue

                    freshness_cutoff = datetime.now(timezone.utc) - timedelta(days=30)
                    latest_seen_at = None
                    latest_views = None
                    stale_channel = False

                    raw_kw_score = 0
                    sample = None
                    pending = []

                    # Collect messages.
                    async for m in client.iter_messages(full, limit=SCAN_LIMIT):
                        if latest_seen_at is None:
                            latest_seen_at = getattr(m, "date", None)
                            latest_views = getattr(m, "views", None)
                            if latest_seen_at is None:
                                log.debug(
                                    "scan: skipping %s (cannot determine last message date)",
                                    getattr(full, "username", None) or full.id,
                                )
                                stale_channel = True
                            else:
                                if latest_seen_at.tzinfo is None:
                                    latest_seen_at = latest_seen_at.replace(tzinfo=timezone.utc)
                                else:
                                    latest_seen_at = latest_seen_at.astimezone(timezone.utc)
                                if latest_seen_at < freshness_cutoff:
                                    log.debug(
                                        "scan: skipping %s (last message %s older than 30 days, views=%s)",
                                        getattr(full, "username", None) or full.id,
                                        latest_seen_at.isoformat(),
                                        latest_views,
                                    )
                                    stale_channel = True
                        if stale_channel:
                            break

                        if not m or not getattr(m, "message", None):
                            continue
                        text = m.message or ""

                        # Simple keyword hits (DB recalculates importance later).
                        hits = [kw for kw in KEYWORDS if re.search(rf"\b{re.escape(kw)}\b", text, re.I)]
                        if hits:
                            raw_kw_score += min(5, len(set(map(str.lower, hits))))
                            if sample is None:
                                sample = text[:600]

                            h = content_hash(text)
                            imp_pre = importance(
                                None,
                                len(hits),
                                getattr(m, "views", None),
                                getattr(m, "forwards", None),
                                m.date,
                            )
                            pending.append(
                                (
                                    m.id,
                                    chat.id,
                                    m.date,
                                    text,
                                    list(set(map(str.lower, hits))),
                                    getattr(m, "views", None),
                                    getattr(m, "forwards", None),
                                    imp_pre,
                                    h,
                                )
                            )

                        # Extract possible new sources.
                        users, invites = extract_links_and_mentions(text)
                        for u in users:
                            enqueue_candidate(cur, u, chat.id, m.id, "text_user")
                        for inv in invites:
                            enqueue_candidate(cur, inv, chat.id, m.id, "text_invite")

                        # Source from forward.
                        if m.fwd_from and getattr(m.fwd_from, "from_id", None):
                            try:
                                src = await client.get_entity(m.fwd_from.from_id)
                                uname = getattr(src, "username", None)
                                if uname:
                                    enqueue_candidate(cur, f"@{uname}", chat.id, m.id, "forward_src")
                            except Exception:
                                pass

                    # If the channel is relevant, upsert and store messages.
                    if not stale_channel and raw_kw_score > 0:
                        if latest_seen_at is not None:
                            log.debug(
                                "scan: %s latest message at %s (views=%s)",
                                getattr(full, "username", None) or full.id,
                                latest_seen_at.isoformat(),
                                latest_views,
                            )
                        about = getattr(full, "about", None)
                        username = getattr(chat, "username", None)
                        title = getattr(chat, "title", None)
                        subs = subs_hint

                        log.info(
                            "scan: channel %s raw_keyword_score=%s (channel_score recalculated in DB)",
                            username or chat.id,
                            raw_kw_score,
                        )

                        upsert_channel(cur, chat.id, username, title, about, sample, raw_kw_score, subs, None)
                        inserted_channels += 1

                        for (mid, cid, ts, txt, matched, v, fwd, imp_pre, h) in pending:
                            insert_message(cur, mid, cid, ts, txt, matched, v, fwd, imp_pre, h)
                            inserted_msgs += 1
                    elif stale_channel:
                        continue

        # --- aggregation pipeline on DB side ---
        log.info("agg: refresh_all()… (raw_keyword_scores persisted, channel_score will be recalculated in DB)")
        refresh_all(conn, window_days=14, half_life_hours=12, limit=500)
        log.info("agg: refresh_all() ok")

        # --- totals ---
        with conn.cursor() as cur:
            cur.execute("SELECT COUNT(*) FROM channels")
            ch = cur.fetchone()[0]
            cur.execute("SELECT COUNT(*) FROM messages")
            ms = cur.fetchone()[0]

        log.info(
            "Done. New/updated channels: %d; messages inserted: %d; totals: channels=%d, messages=%d",
            inserted_channels,
            inserted_msgs,
            ch,
            ms,
        )

    finally:
        # Close resources cleanly.
        try:
            if client:
                await client.disconnect()
        finally:
            if conn:
                try:
                    conn.close()
                except Exception:
                    pass


if __name__ == "__main__":
    asyncio.run(main())
