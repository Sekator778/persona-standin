# seed_joined.py
import os
import sys
import asyncio
import logging

from telethon import TelegramClient
from telethon.tl import types as tl
from telethon.tl.functions.account import UpdateNotifySettingsRequest

from config import API_ID, API_HASH, SESSION_NAME, SESSION_DIR, PG_DSN
from db import get_conn, upsert_channel

LOG_DIR = os.getenv("LOG_DIR", "/app/logs")
os.makedirs(LOG_DIR, exist_ok=True)
os.makedirs(SESSION_DIR, exist_ok=True)

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    handlers=[
        logging.FileHandler(os.path.join(LOG_DIR, "seed_joined.log"), encoding="utf-8"),
        logging.StreamHandler(sys.stdout),
    ],
)
log = logging.getLogger("seed")

SESSION_PATH = os.path.join(SESSION_DIR, f"{SESSION_NAME}.session")

async def mute_dialog(client: TelegramClient, entity):
    ip = await client.get_input_entity(entity)
    settings = tl.InputPeerNotifySettings(
        mute_until=2_147_483_647,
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
        log.warning("SKIP_MIGRATIONS flag is deprecated - the schema is managed by Liquibase.")

    seeded = muted = 0
    with conn:
        with conn.cursor() as cur:
            async for d in client.iter_dialogs():
                ent = d.entity
                # We care about channels and supergroups.
                if isinstance(ent, (tl.Channel,)) and (getattr(ent, "megagroup", False) or getattr(ent, "broadcast", False)):
                    ch_id = ent.id
                    uname = getattr(ent, "username", None)
                    title = getattr(ent, "title", None)
                    about = None  # can be fetched via client.get_entity(ent) if needed
                    subs = getattr(ent, "participants_count", None) or getattr(ent, "participants", None)

                    # Upsert channel.
                    upsert_channel(cur, ch_id, uname, title, about, None, 0.0, subs, None)
                    # Set join/mute status.
                    cur.execute(
                        """
                        UPDATE tgscan.channels
                           SET join_status='joined',
                               joined_at = COALESCE(joined_at, now()),
                               mute_status=COALESCE(mute_status,'pending')
                         WHERE id = %s
                        """,
                        (ch_id,),
                    )
                    seeded += 1

                    # Mute (safe to call repeatedly, idempotent).
                    try:
                        await mute_dialog(client, ent)
                        cur.execute(
                            "UPDATE tgscan.channels SET mute_status='muted', muted_at = COALESCE(muted_at, now()), mute_last_error=NULL WHERE id=%s",
                            (ch_id,),
                        )
                        muted += 1
                    except Exception as e:
                        cur.execute(
                            "UPDATE tgscan.channels SET mute_status='failed', mute_last_error=%s WHERE id=%s",
                            (f"{type(e).__name__}: {e}", ch_id),
                        )

    conn.commit()
    log.info("seed_joined done: seeded=%d muted=%d", seeded, muted)
    await client.disconnect()
    conn.close()

if __name__ == "__main__":
    asyncio.run(main())
