# mute_all.py
import os
import sys
import asyncio
import logging

from telethon import TelegramClient
from telethon.errors import FloodWaitError
from telethon.tl import types as tl
from telethon.tl.functions.account import UpdateNotifySettingsRequest

from config import API_ID, API_HASH, SESSION_NAME, SESSION_DIR, PG_DSN
from db import get_conn

LOG_DIR = os.getenv("LOG_DIR", "/app/logs")
os.makedirs(LOG_DIR, exist_ok=True)
os.makedirs(SESSION_DIR, exist_ok=True)

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    handlers=[
        logging.FileHandler(os.path.join(LOG_DIR, "mute_all.log"), encoding="utf-8"),
        logging.StreamHandler(sys.stdout),
    ],
)
log = logging.getLogger("mute_all")

SESSION_PATH = os.path.join(SESSION_DIR, f"{SESSION_NAME}.session")
BATCH_LIMIT = int(os.getenv("MUTE_BATCH_LIMIT", "500"))
PAUSE_SECONDS = float(os.getenv("MUTE_PAUSE_SECONDS", "1.0"))

def fetch_joined_unmuted_ids(conn):
    with conn.cursor() as cur:
        cur.execute(
            """
            SELECT id
             FROM tgscan.channels
            WHERE join_status = 'joined'
               AND COALESCE(mute_status,'') <> 'muted'
             ORDER BY joined_at NULLS LAST, channel_score DESC NULLS LAST
             LIMIT %s
            """,
            (BATCH_LIMIT,),
        )
        return [r[0] for r in cur.fetchall()]

def mark_muted(conn, ch_id: int):
    with conn.cursor() as cur:
        cur.execute(
            """
            UPDATE tgscan.channels
               SET mute_status = 'muted',
                   muted_at = now(),
                   mute_last_error = NULL
             WHERE id = %s
            """,
            (ch_id,),
        )
    conn.commit()

def mark_mute_failed(conn, ch_id: int, err: str):
    with conn.cursor() as cur:
        cur.execute(
            "UPDATE tgscan.channels SET mute_status='failed', mute_last_error=%s WHERE id=%s",
            (err, ch_id),
        )
    conn.commit()

def mark_mute_pending(conn, ch_id: int, err: str):
    with conn.cursor() as cur:
        cur.execute(
            """
            UPDATE tgscan.channels
               SET mute_status = 'pending',
                   mute_last_error = %s
             WHERE id = %s
            """,
            (err, ch_id),
        )
    conn.commit()

async def mute_by_id(client: TelegramClient, ch_id: int):
    ip = await client.get_input_entity(ch_id)
    settings = tl.InputPeerNotifySettings(
        mute_until=2_147_483_647,  # forever
        show_previews=None,
        silent=None,
        sound=None,
        stories_muted=None,
        stories_hide_sender=None,
        stories_sound=None,
    )
    await client(
        UpdateNotifySettingsRequest(
            peer=tl.InputNotifyPeer(ip),
            settings=settings,
        )
    )

async def main():
    client = TelegramClient(SESSION_PATH, API_ID, API_HASH)
    await client.connect()
    if not await client.is_user_authorized():
        log.error('Authorized user session required. Run: docker compose run --rm -it -v "%%cd%%\\data:/app/data" scanner')
        await client.disconnect()
        return

    conn = get_conn(PG_DSN)
    if os.getenv("SKIP_MIGRATIONS"):
        log.warning("SKIP_MIGRATIONS is deprecated - the database must be provisioned by Liquibase.")

    ids = fetch_joined_unmuted_ids(conn)
    if not ids:
        log.info("No unprocessed channels to mute.")
        await client.disconnect()
        return

    ok = fail = 0
    flood_wait_encountered = False
    for ch_id in ids:
        try:
            await mute_by_id(client, ch_id)
            mark_muted(conn, ch_id)
            log.info("✓ muted %s", ch_id)
            ok += 1
            if PAUSE_SECONDS > 0:
                await asyncio.sleep(PAUSE_SECONDS)
        except FloodWaitError as e:
            wait_seconds = int(getattr(e, "seconds", 0))
            err_msg = f"flood_wait_{wait_seconds}s"
            mark_mute_pending(conn, ch_id, err_msg)
            log.warning(
                "! mute deferred %s: wait %s seconds required (UpdateNotifySettingsRequest) — stopping batch",
                ch_id,
                wait_seconds,
            )
            flood_wait_encountered = True
            break
        except Exception as e:
            mark_mute_failed(conn, ch_id, f"{type(e).__name__}: {e}")
            log.warning("! mute failed %s: %s", ch_id, e)
            fail += 1

    if flood_wait_encountered:
        log.info("mute_all partial: ok=%d fail=%d deferred_due_to_flood=1", ok, fail)
    else:
        log.info("mute_all done: ok=%d fail=%d", ok, fail)
    await client.disconnect()

if __name__ == "__main__":
    asyncio.run(main())
