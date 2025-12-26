# report.py
import os
import datetime as dt
import psycopg2.extras

from config import PG_DSN, LOG_DIR
from db import get_conn  # <-- important: sets search_path to tgscan

os.makedirs(LOG_DIR, exist_ok=True)

def main():
    now = dt.datetime.utcnow().replace(microsecond=0)
    stamp = now.strftime("%Y-%m-%d %H:%M")

    conn = get_conn(PG_DSN)
    with conn:
        with conn.cursor(cursor_factory=psycopg2.extras.DictCursor) as cur:
            # After get_conn(), short table names (channels/messages) are available.
            cur.execute("SELECT COUNT(*) FROM channels;")
            total_channels = cur.fetchone()[0]

            cur.execute("SELECT COUNT(*) FROM messages;")
            total_messages = cur.fetchone()[0]

            # Top channels by channel_score (+ diagnostic metrics).
            cur.execute("""
                SELECT
                  COALESCE(title, '') AS title,
                  COALESCE(username, '') AS username,
                  COALESCE(channel_score, 0)::float AS channel_score,
                  COALESCE(raw_keyword_score, 0)::float AS raw_keyword_score,
                  COALESCE(score_influence, 0)::float AS score_influence,
                  COALESCE(score_relevance, 0)::float AS score_relevance,
                  COALESCE(score_activity, 0)::float AS score_activity,
                  COALESCE(weight, 0)::float AS weight,
                  COALESCE(subscribers, 0) AS subs
                FROM channels
                ORDER BY channel_score DESC NULLS LAST, subscribers DESC NULLS LAST
                LIMIT 25;
            """)
            top = cur.fetchall()

    # Build markdown output.
    lines = []
    lines.append(f"# Telegram Finance/Crypto — Report {stamp}")
    lines.append("")
    lines.append(f"- Total channels: **{total_channels}**")
    lines.append(f"- Total messages: **{total_messages}**")
    lines.append("")
    lines.append("## Top 25 channels by channel_score")

    if not top:
        lines.append("_no data yet_")
    else:
        for i, row in enumerate(top, 1):
            title = row["title"] or "(no title)"
            uname = row["username"]
            channel_score = f"{row['channel_score']:.2f}"
            influence = f"{row['score_influence']:.2f}"
            relevance = f"{row['score_relevance']:.2f}"
            activity = f"{row['score_activity']:.2f}"
            weight = f"{row['weight']:.2f}"
            raw_kw = f"{row['raw_keyword_score']:.1f}"
            subs = row["subs"]
            uname_display = f"@{uname}" if uname else "(no username)"
            lines.append(
                f"{i}. {title} — {uname_display} — channel_score: {channel_score} "
                f"(influence {influence}, relevance {relevance}, activity {activity}, weight {weight}, raw_kw {raw_kw}) "
                f"— subs: {subs}"
            )

    out_path = os.path.join(LOG_DIR, "last_summary.md")
    with open(out_path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))

    print(f"Summary written to {out_path}")

if __name__ == "__main__":
    main()
