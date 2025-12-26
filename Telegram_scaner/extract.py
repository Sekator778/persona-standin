import hashlib
from config import LINK_USER_RE, AT_RE, INVITE_RE

def extract_links_and_mentions(text: str):
    users = set(LINK_USER_RE.findall(text or "")) | set(AT_RE.findall(text or ""))
    invites = []
    m = INVITE_RE.search(text or "")
    if m:
        invites.append(m.group(1))
    user_candidates = [f"@{u}" for u in users]
    invite_candidates = [f"https://t.me/+{h}" for h in invites]
    return user_candidates, invite_candidates

def content_hash(text: str):
    if not text: return None
    normalized = " ".join(text.split()).lower()
    return hashlib.sha1(normalized.encode("utf-8")).hexdigest()
