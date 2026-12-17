"""Arbor's scripted client (join_bot.py) with one more console cue, for right-clicking a merchant.

  arbor-cue clicknear    right-clicks the entity (not a player, not a packet-only display) that appeared nearest to this client

Usage: ARBOR_REPO=<arbor checkout> python3 -I shop_bot.py <port> <name> <seconds> --events [--dialog --answer-dialog=...]
Everything else is join_bot.py's own behaviour. Offline-mode, loopback test servers only.
"""
import importlib.util, os, struct, sys

spec = importlib.util.spec_from_file_location("join_bot", os.path.join(os.environ["ARBOR_REPO"], "scripts", "join_bot.py"))
jb = importlib.util.module_from_spec(spec)
sys.modules["join_bot"] = jb
spec.loader.exec_module(jb)

DISPLAYS = set(jb.ENTITY_TYPE_MODEL_PARTS) | {jb.ENTITY_TYPE_TEXT_DISPLAY}
seen = {}   # entity id -> (registry id of the type, x, y, z) where it appeared
plain_recv, plain_cue = jb.Conn.recv, jb.run_cue


def recv(self):
    pid, data = plain_recv(self)
    if pid == jb.CB_ADD_ENTITY:   # entity id varint, UUID, type varint, x y z doubles, ...; other states reuse the number
        try:
            eid, p = jb._varint_at(data, 0)
            etype, p = jb._varint_at(data, p + 16)
            seen[eid] = (etype,) + struct.unpack(">ddd", data[p:p + 24])
        except (IndexError, struct.error):
            pass
    return pid, data


def run_cue(c, cue, entities, args=(), pos=None):
    if cue != "clicknear":
        return plain_cue(c, cue, entities, args, pos)
    near = sorted((sum((a - b) ** 2 for a, b in zip(v[1:], pos)), eid) for eid, v in seen.items() if v[0] not in DISPLAYS)
    if not near:
        print("bot: no entity in sight", flush=True)
        return
    dist, eid = near[0]
    print("bot: clicking entity %d (type %d) %.1f blocks away" % (eid, seen[eid][0], dist ** 0.5), flush=True)
    plain_cue(c, "interact", [eid], (), pos)


jb.Conn.recv, jb.run_cue = recv, run_cue
jb.main()
