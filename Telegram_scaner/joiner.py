# joiner.py
import os
import asyncio
import logging
import sys
import time
import re

from telethon import TelegramClient
from telethon.errors import (
    UserAlreadyParticipantError,
    FloodWaitError,
    UsernameNotOccupiedError,
    InviteHashInvalidError,
    InviteHashExpiredError,
    ChannelsTooMuchError,
    ChatAdminRequiredError,
    InviteRequestSentError,  # <— IMPORTANT: join request sent, wait for admin approval
)
from telethon.tl.functions.channels import JoinChannelRequest
from telethon.tl.functions.messages import ImportChatInviteRequest
from telethon.tl.functions.account import UpdateNotifySettingsRequest
from telethon.tl import types as tl

from config import API_ID, API_HASH, SESSION_NAME, SESSION_DIR, PG_DSN
from db import get_conn

# ---------- logging ----------
LOG_DIR = os.getenv("LOG_DIR", "/app/logs")
os.makedirs(LOG_DIR, exist_ok=True)
os.makedirs(SESSION_DIR, exist_ok=True)
logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
    handlers=[
        logging.FileHandler(os.path.join(LOG_DIR, "joiner.log"), encoding="utf-8"),
        logging.StreamHandler(sys.stdout),
    ],
)
log = logging.getLogger("joiner")

SESSION_PATH = os.path.join(SESSION_DIR, f"{SESSION_NAME}.session")

JOIN_BATCH_LIMIT = int(os.getenv("JOIN_BATCH_LIMIT", "50"))
SLEEP_SECONDS = float(os.getenv("JOIN_SLEEP_SECONDS", "2"))

INVITE_RE = re.compile(
    r'(?:https?://)?t\.me/(?:\+|joinchat/)([A-Za-z0-9_-]+)',
    re.IGNORECASE
)

def fetch_join_batch(cur, limit: int):
    """
    Take channels with username that haven't been joined yet,
    and whose status is not 'joined' or 'requested' (avoid spamming requests).

    Prioritize by multi-factor score:
    - 40% channel_score (overall quality, fallback to raw_keyword_score)
    - 30% weight (reliability based on consensus/novelty)
    - 20% subscribers (audience size, normalized)
    - 10% recency (activity over the last 7 days)

    Also avoid channels with many failed join attempts.

    IMPORTANT: If channel_score is not calculated yet (= NULL/0), use raw_keyword_score
    as a temporary metric until messages accumulate and fn_recalc_channel_score() runs.
    """
    cur.execute(
        """
        SELECT id, username, title
        FROM tgscan.channels
        WHERE COALESCE(username,'') <> ''
          AND COALESCE(join_status,'') NOT IN ('joined','requested')
          AND COALESCE(join_attempts, 0) < 3  -- Skip channels with 3+ failed join attempts
        ORDER BY
          -- Multi-factor weighted quality score (0-100 range)
          (
            -- Use channel_score if available, else fallback to raw_keyword_score (0-100 range)
            COALESCE(channel_score * 100, raw_keyword_score, 0) * 0.4 +          -- 0-100 * 0.4 = max 40
            COALESCE(weight, 0) * 100 * 0.3 +                                    -- 0-1 * 100 * 0.3 = max 30
            LEAST(100, COALESCE(subscribers, 0)::NUMERIC / 1000) * 0.2 +        -- normalized 0-100 * 0.2 = max 20
            CASE WHEN last_seen > NOW() - INTERVAL '7 days' THEN 100 ELSE 0 END * 0.1  -- 100 * 0.1 = max 10
          ) DESC,
          -- Tiebreaker: fewer join attempts = better
          COALESCE(join_attempts, 0) ASC,
          -- Final fallback (prefer calculated score over raw keyword score)
          COALESCE(channel_score, raw_keyword_score, 0) DESC
        LIMIT %s
        """,
        (limit,),
    )
    return cur.fetchall()

def mark_status(cur, ch_id: int, status: str, err: str | None = None):
    cur.execute(
        """
        UPDATE tgscan.channels
           SET join_status = %s,
               join_attempts = COALESCE(join_attempts,0) + 1,
               join_last_error = %s,
               joined_at = CASE WHEN %s='joined' THEN now() ELSE joined_at END
         WHERE id = %s
        """,
        (status, err, status, ch_id),
    )

async def join_any(client: TelegramClient, target: str):
    """
    target: @username | username | https://t.me/+HASH | https://t.me/joinchat/HASH
    """
    m = INVITE_RE.search(target)
    if m:
        return await client(ImportChatInviteRequest(m.group(1)))

    uname = target.lstrip("@")
    entity = await client.get_entity(uname)
    return await client(JoinChannelRequest(entity))

async def mute_dialog(client: TelegramClient, target: str):
    """
    Mute notifications for the channel.
    """
    input_peer = await client.get_input_entity(target)
    settings = tl.InputPeerNotifySettings(
        mute_until=2_147_483_647,  # "forever"
        show_previews=None,
        silent=None,
        sound=None,
        stories_muted=None,
        stories_hide_sender=None,
        stories_sound=None,
    )
    await client(
        UpdateNotifySettingsRequest(
            peer=tl.InputNotifyPeer(input_peer),
            settings=settings,
        )
    )

async def main():
    # Telegram session
    client = TelegramClient(SESSION_PATH, API_ID, API_HASH)
    await client.connect()
    if not await client.is_user_authorized():
        log.error(
            'Authorized user session required. Run: docker compose run --rm -it -v "%%cd%%\\data:/app/data" scanner'
        )
        await client.disconnect()
        return

    # DB + migrations are idempotent (fast).
    conn = get_conn(PG_DSN)
    if os.getenv("SKIP_MIGRATIONS"):
        log.warning("SKIP_MIGRATIONS is deprecated; Liquibase provisions the schema.")

    processed = joined = failed = requested = 0

    with conn:
        with conn.cursor() as cur:
            rows = fetch_join_batch(cur, JOIN_BATCH_LIMIT)
            if not rows:
                log.info("No join candidates.")
                await client.disconnect()
                return

            for (ch_id, username, title) in rows:
                target = f"@{username}"
                try:
                    log.info("→ Join %s (%s)", target, title or "")
                    await join_any(client, target)

                    # If we got here without exceptions, join succeeded:
                    mark_status(cur, ch_id, "joined", None)
                    conn.commit()
                    log.info("✓ joined %s", target)

                    # After successful join, mute.
                    try:
                        await mute_dialog(client, target)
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
                        log.info("✓ muted %s", target)
                    except Exception as mex:
                        cur.execute(
                            "UPDATE tgscan.channels SET mute_status='failed', mute_last_error=%s WHERE id=%s",
                            (f"mute:{type(mex).__name__}", ch_id),
                        )
                        conn.commit()
                        log.warning("! mute failed %s: %s", target, mex)

                    joined += 1

                except InviteRequestSentError:
                    # IMPORTANT: this is not an error — request sent, waiting for admin approval.
                    mark_status(cur, ch_id, "requested", None)
                    conn.commit()
                    requested += 1
                    log.info("= request sent %s - waiting for admin approval", target)
                    # Cannot mute yet — dialog appears only after approval.
                    # seed_joined.py will pick this up later.

                except UserAlreadyParticipantError:
                    mark_status(cur, ch_id, "joined", None)
                    conn.commit()
                    log.info("= already in %s", target)
                    try:
                        await mute_dialog(client, target)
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
                    except Exception:
                        pass
                    joined += 1

                except UsernameNotOccupiedError:
                    mark_status(cur, ch_id, "failed", "username_not_found")
                    conn.commit()
                    log.warning("! %s: username not found", target)
                    failed += 1

                except ChannelsTooMuchError:
                    mark_status(cur, ch_id, "failed", "channels_too_much_limit")
                    conn.commit()
                    log.error("! channels limit reached - stopping batch")
                    failed += 1
                    break

                except FloodWaitError as e:
                    mark_status(cur, ch_id, "failed", f"flood_wait_{e.seconds}s")
                    conn.commit()
                    log.error("! flood wait %ss - stopping batch", e.seconds)
                    failed += 1
                    break

                except (InviteHashInvalidError, InviteHashExpiredError):
                    mark_status(cur, ch_id, "failed", "invite_invalid_or_expired")
                    conn.commit()
                    log.warning("! %s: invite invalid/expired", target)
                    failed += 1

                except ChatAdminRequiredError:
                    mark_status(cur, ch_id, "failed", "admin_required")
                    conn.commit()
                    log.warning("! %s: admin_required", target)
                    failed += 1

                except Exception as ex:
                    mark_status(cur, ch_id, "failed", f"unexpected:{type(ex).__name__}")
                    conn.commit()
                    log.exception("! %s: %s", target, ex)
                    failed += 1

                processed += 1
                await asyncio.sleep(SLEEP_SECONDS)

    log.info(
        "joiner done: processed=%d joined=%d requested=%d failed=%d",
        processed, joined, requested, failed
    )
    await client.disconnect()

if __name__ == "__main__":
    asyncio.run(main())
