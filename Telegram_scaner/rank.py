import math
from datetime import datetime, timezone

def kw_boost(hits_len: int):
    return min(1.0, hits_len/3.0)

def time_decay(ts: datetime, tau_hours=72):
    if not ts: return 1.0
    now = datetime.now(timezone.utc)
    dt_hours = (now - ts).total_seconds()/3600.0
    return math.exp(-dt_hours / tau_hours)

def normalize_log(x, max_ref):
    if not x: return 0.0
    return math.log1p(x) / math.log1p(max_ref)

def importance(channel_weight, hits_len, views, fwd, posted_at):
    return (
        0.40 * (channel_weight or 0) +
        0.25 * kw_boost(hits_len) +
        0.20 * normalize_log(views or 0, 10000) +
        0.10 * normalize_log(fwd or 0, 300) +
        0.05 * time_decay(posted_at, 72)
    )
