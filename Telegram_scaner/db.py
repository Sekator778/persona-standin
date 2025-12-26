# db.py
import os
import logging
import psycopg2
import psycopg2.extras

# ---- ENV / constants ----
PG_SCHEMA = os.getenv("PG_SCHEMA", "tgscan")             # schema is managed by Liquibase; tgscan by default

log = logging.getLogger("db")

def get_conn(dsn: str):
    """
    Opens a connection and sets search_path plus useful session settings.
    """
    conn = psycopg2.connect(dsn)
    with conn.cursor() as cur:
        # Work within our schema with public as fallback.
        cur.execute(f"SET search_path TO {PG_SCHEMA}, public;")
        # Minor session hygiene.
        cur.execute("SET client_min_messages TO WARNING;")
        cur.execute("SET lock_timeout TO '5s';")
        cur.execute("SET idle_in_transaction_session_timeout TO '30s';")
    conn.commit()
    return conn

# ---------- data helpers (use fully qualified table names) ----------

def upsert_channel(cur, ch_id, username, title, about, sample_text, raw_keyword_score, subscribers=None, raw=None):
    cur.execute(f"""
      INSERT INTO {PG_SCHEMA}.channels (id, username, title, description, sample_message, tags, raw_keyword_score, subscribers, raw, last_seen)
      VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
      ON CONFLICT (id) DO UPDATE SET
        username=EXCLUDED.username,
        title=EXCLUDED.title,
        description=EXCLUDED.description,
        sample_message=EXCLUDED.sample_message,
        raw_keyword_score=EXCLUDED.raw_keyword_score,
        subscribers=EXCLUDED.subscribers,
        raw=EXCLUDED.raw,
        last_seen=now();
    """, (ch_id, username, title, about, sample_text, ['finance','crypto'], float(raw_keyword_score), subscribers, raw))

def insert_message(cur, mid, ch_id, posted_at, text, matched_keywords,
                   views=None, forwards=None, importance=None, content_hash=None):
    cur.execute(f"""
      INSERT INTO {PG_SCHEMA}.messages
        (msg_id, channel_id, posted_at, text, matched_keywords, views, forwards, importance, content_hash)
      VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)
      ON CONFLICT DO NOTHING;
    """, (mid, ch_id, posted_at, text, matched_keywords, views, forwards, importance, content_hash))

def enqueue_candidate(cur, candidate, src_ch_id, src_msg_id, note=None):
    cur.execute(f"""
      INSERT INTO {PG_SCHEMA}.channel_candidates (candidate, source_channel, source_msg_id, note)
      VALUES (%s,%s,%s,%s)
      ON CONFLICT DO NOTHING;
    """, (candidate, src_ch_id, src_msg_id, note))

def refresh_all(conn, window_days: int = 14, half_life_hours: float = 12.0, limit: int = 500):
    """
    Refreshes aggregates/weights/importance via Liquibase-managed functions.
    """
    log.info("db: refresh_all(window_days=%s, half_life_hours=%s, limit=%s)", window_days, half_life_hours, limit)
    with conn:
        with conn.cursor() as cur:
            cur.execute(f"SET search_path TO {PG_SCHEMA}, public;")
            cur.execute(f"SELECT {PG_SCHEMA}.fn_refresh_all(%s,%s,%s);", (window_days, half_life_hours, limit))
    log.info("db: refresh_all ok")
