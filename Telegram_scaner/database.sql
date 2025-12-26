-- migrations.sql
-- ===============  NAMESPACE  ===============
CREATE SCHEMA IF NOT EXISTS tgscan;

-- ===============  TABLES  ===============
-- Channels
CREATE TABLE IF NOT EXISTS tgscan.channels (
  id               BIGINT PRIMARY KEY,
  username         TEXT,
  title            TEXT,
  description      TEXT,
  first_seen       TIMESTAMPTZ DEFAULT now(),
  last_seen        TIMESTAMPTZ DEFAULT now(),
  sample_message   TEXT,
  tags             TEXT[],
  score            REAL DEFAULT 0,
  weight           REAL,              -- channel Bayesian weight (0..1)
  subscribers      BIGINT,
  join_status      TEXT,
  join_attempts    INT DEFAULT 0,
  join_last_error  TEXT,
  joined_at        TIMESTAMPTZ,
  mute_status      TEXT,
  muted_at         TIMESTAMPTZ,
  mute_last_error  TEXT,
  reliability_alpha REAL DEFAULT 2,   -- Beta(2,2) prior
  reliability_beta  REAL DEFAULT 2,
  raw              JSONB
);

-- Messages
CREATE TABLE IF NOT EXISTS tgscan.messages (
  msg_id           BIGINT PRIMARY KEY,
  channel_id       BIGINT REFERENCES tgscan.channels(id) ON DELETE CASCADE,
  posted_at        TIMESTAMPTZ,
  text             TEXT,
  matched_keywords TEXT[],
  views            BIGINT,
  forwards         BIGINT,
  importance       REAL,
  content_hash     TEXT,
  cluster_id       TEXT,
  support_count    INT,
  consensus        REAL,
  novelty          REAL
);

-- Candidate queue
CREATE TABLE IF NOT EXISTS tgscan.channel_candidates (
  id              BIGSERIAL PRIMARY KEY,
  candidate       TEXT NOT NULL,     -- '@username' or 'https://t.me/+...'
  source_channel  BIGINT,
  source_msg_id   BIGINT,
  discovered_at   TIMESTAMPTZ DEFAULT now(),
  processed       BOOLEAN DEFAULT FALSE,
  note            TEXT
);

-- Top showcase (overwritten table)
CREATE TABLE IF NOT EXISTS tgscan.agg_top_messages_daily (
  as_of           TIMESTAMPTZ NOT NULL,
  msg_id          BIGINT PRIMARY KEY,
  channel_id      BIGINT NOT NULL,
  posted_at       TIMESTAMPTZ,
  importance      REAL,
  consensus       REAL,
  novelty         REAL,
  views           BIGINT,
  forwards        BIGINT,
  channel_weight  REAL,
  username        TEXT,
  title           TEXT,
  preview         TEXT
);

-- Run logs
CREATE TABLE IF NOT EXISTS tgscan.run_log (
  id        BIGSERIAL PRIMARY KEY,
  run_at    TIMESTAMPTZ DEFAULT now(),
  step      TEXT,
  status    TEXT,
  details   TEXT
);

-- ===============  INDEXES  ===============
CREATE INDEX IF NOT EXISTS idx_cc_processed  ON tgscan.channel_candidates(processed);
CREATE INDEX IF NOT EXISTS idx_msg_hash      ON tgscan.messages(content_hash);
CREATE INDEX IF NOT EXISTS idx_msg_posted_at ON tgscan.messages(posted_at);
CREATE INDEX IF NOT EXISTS idx_ch_last_seen  ON tgscan.channels(last_seen);


-- ===============  HELPERS  ===============
-- Safe log
CREATE OR REPLACE FUNCTION tgscan._log(p_step TEXT, p_status TEXT, p_details TEXT DEFAULT NULL)
RETURNS VOID LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO tgscan.run_log(step, status, details) VALUES (p_step, p_status, p_details);
END$$;

-- ===============  STEP 1: CLUSTERS & CONSENSUS ===============
CREATE OR REPLACE FUNCTION tgscan.fn_update_clusters()
RETURNS VOID LANGUAGE plpgsql AS $$
BEGIN
  PERFORM tgscan._log('clusters','start',NULL);

  -- cluster_id = content_hash; support_count/consensus
  WITH s AS (
    SELECT content_hash AS cluster_id,
           COUNT(DISTINCT channel_id) AS support_count
    FROM tgscan.messages
    WHERE content_hash IS NOT NULL
    GROUP BY 1
  )
  UPDATE tgscan.messages m
  SET cluster_id = m.content_hash,
      support_count = s.support_count,
      consensus = LEAST(1.0, s.support_count / 5.0)
  FROM s
  WHERE m.content_hash = s.cluster_id;

  -- novelty: proximity to first appearance time in a cluster (24h decay)
  WITH firsts AS (
    SELECT cluster_id, MIN(posted_at) AS first_time
    FROM tgscan.messages
    WHERE cluster_id IS NOT NULL
    GROUP BY 1
  )
  UPDATE tgscan.messages m
  SET novelty = GREATEST(0.0, 1.0 - EXTRACT(EPOCH FROM (m.posted_at - f.first_time))/3600.0 / 24.0)
  FROM firsts f
  WHERE m.cluster_id = f.cluster_id;

  PERFORM tgscan._log('clusters','ok',NULL);
END$$;


-- ===============  STEP 2: CHANNEL RELIABILITY (BAYES) ===============
CREATE OR REPLACE FUNCTION tgscan.fn_update_channel_reliability(p_window_days INT DEFAULT 14)
RETURNS VOID LANGUAGE plpgsql AS $$
BEGIN
  PERFORM tgscan._log('reliability','start',NULL);

  WITH q AS (
    SELECT channel_id,
           SUM( (COALESCE(consensus,0) >= 0.6 OR COALESCE(novelty,0) >= 0.8)::int ) AS succ,
           SUM( (COALESCE(consensus,0) <  0.6 AND COALESCE(novelty,0) <  0.8)::int ) AS fail
    FROM tgscan.messages
    WHERE posted_at >= now() - (p_window_days || ' days')::interval
    GROUP BY channel_id
  )
  UPDATE tgscan.channels c
  SET reliability_alpha = GREATEST(1, c.reliability_alpha + q.succ),
      reliability_beta  = GREATEST(1, c.reliability_beta  + q.fail),
      weight            = (c.reliability_alpha) / NULLIF(c.reliability_alpha + c.reliability_beta,0)
  FROM q
  WHERE c.id = q.channel_id;

  PERFORM tgscan._log('reliability','ok',NULL);
END$$;


-- ===============  STEP 3: IMPORTANCE (IN DB) ===============
-- Helper SQL function for log normalization
CREATE OR REPLACE FUNCTION tgscan._norm_log(x BIGINT, ref BIGINT)
RETURNS DOUBLE PRECISION LANGUAGE sql IMMUTABLE AS $$
  SELECT CASE WHEN x IS NULL OR x <= 0 THEN 0
              ELSE LN(1 + x::double precision) / LN(1 + ref::double precision)
         END;
$$;

-- Recalculate importance using the advanced formula
CREATE OR REPLACE FUNCTION tgscan.fn_recalc_importance(p_half_life_hours DOUBLE PRECISION DEFAULT 12)
RETURNS VOID LANGUAGE plpgsql AS $$
BEGIN
  PERFORM tgscan._log('importance','start',NULL);

  UPDATE tgscan.messages m
  SET importance = (
    -- weights: R 0.35, S 0.25, E 0.20, T 0.15, K 0.05 (K=0 for now)
    0.35 * COALESCE(c.weight,0) +
    0.25 * (0.7*COALESCE(m.consensus,0) + 0.3*COALESCE(m.novelty,0)) +
    0.20 * (
      0.6 * tgscan._norm_log(m.views, 10000) * LEAST(1.0, COALESCE(m.views,0)::double precision / NULLIF(GREATEST(1, COALESCE(c.subscribers,1)),0)) +
      0.4 * tgscan._norm_log(m.forwards, 300)
    ) +
    0.15 * POWER(0.5, GREATEST(0.0, EXTRACT(EPOCH FROM (now() AT TIME ZONE 'utc' - m.posted_at))/3600.0) / NULLIF(p_half_life_hours,0)) +
    0.05 * 0.0
  )
  FROM tgscan.channels c
  WHERE c.id = m.channel_id;

  PERFORM tgscan._log('importance','ok',NULL);
END$$;


-- ===============  STEP 4: TOP SHOWCASE ===============
CREATE OR REPLACE FUNCTION tgscan.fn_build_agg_top_daily(p_limit INT DEFAULT 500)
RETURNS VOID LANGUAGE plpgsql AS $$
BEGIN
  PERFORM tgscan._log('agg_daily','start',NULL);

  -- Overwrite the showcase with the last 24 hours state
  DELETE FROM tgscan.agg_top_messages_daily;

  INSERT INTO tgscan.agg_top_messages_daily(
    as_of, msg_id, channel_id, posted_at, importance, consensus, novelty,
    views, forwards, channel_weight, username, title, preview
  )
  SELECT
    now() AT TIME ZONE 'utc' AS as_of,
    m.msg_id, m.channel_id, m.posted_at, m.importance, m.consensus, m.novelty,
    m.views, m.forwards, c.weight, c.username, c.title, LEFT(m.text, 240)
  FROM tgscan.messages m
  JOIN tgscan.channels c ON c.id = m.channel_id
  WHERE m.posted_at >= now() - interval '24 hours'
  ORDER BY m.importance DESC NULLS LAST
  LIMIT p_limit;

  PERFORM tgscan._log('agg_daily','ok',NULL);
END$$;


-- ===============  MASTER: MAIN PIPELINE ===============
CREATE OR REPLACE FUNCTION tgscan.fn_refresh_all(
  p_window_days INT DEFAULT 14,
  p_half_life_hours DOUBLE PRECISION DEFAULT 12,
  p_limit INT DEFAULT 500
) RETURNS VOID LANGUAGE plpgsql AS $$
BEGIN
  PERFORM tgscan.fn_update_clusters();
  PERFORM tgscan.fn_update_channel_reliability(p_window_days);
  PERFORM tgscan.fn_recalc_importance(p_half_life_hours);
  PERFORM tgscan.fn_build_agg_top_daily(p_limit);
END$$;
