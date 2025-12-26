# notify.py
import datetime as dt
from telethon import functions, types

# mute_until: for "forever" use a far-future timestamp (or 2**31-1)
FOREVER_TS = 2**31 - 1

async def mute_dialog(client, entity, forever: bool = True, hours: int | None = None):
    """
    Disable notifications for a dialog (channel/chat).
    forever=True  -> forever
    forever=False -> for the specified number of hours (default 8)
    """
    peer = await client.get_input_entity(entity)
    if forever:
        mute_until = dt.datetime.utcfromtimestamp(FOREVER_TS)
    else:
        mute_until = dt.datetime.utcnow() + dt.timedelta(hours=hours or 8)

    settings = types.InputPeerNotifySettings(mute_until=mute_until)
    return await client(functions.account.UpdateNotifySettingsRequest(
        peer=types.InputNotifyPeer(peer),
        settings=settings
    ))
