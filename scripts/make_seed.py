"""Turns seed_source.txt into the app's seed.json. Fails loudly on any undefined or conflicting player."""
import json, re, pathlib

HERE = pathlib.Path(__file__).parent
ROLES = {"B": "BATTER", "W": "WICKETKEEPER", "A": "ALL_ROUNDER", "P": "PACE", "S": "SPIN"}
HANDS = {"l": "LEFT", "r": "RIGHT", "": None}

lines = [l.strip() for l in (HERE / "seed_source.txt").read_text().splitlines()
         if l.strip() and not l.startswith("#")]
split = lines.index("%VENUES")
players, teams, venues = {}, [], []

# First pass defines players, so a bare name may refer to a definition further down.
rosters = []
for header, squad in zip(lines[:split:2], lines[1:split:2]):
    kind, short, name, colour, label = header[1:].split("|")
    keys = []
    for item in squad.split(", "):
        m = re.fullmatch(r"(.+?)(?: ([BWAPS])([lr]?))?", item)
        key, role, hand = m.groups()
        if role:
            record = (ROLES[role], HANDS[hand])
            assert players.get(key, record) == record, f"conflict: {key}"
            players[key] = record
        keys.append(key)
    assert len(set(keys)) == len(keys) >= 11, f"{name}: duplicate or short squad"
    rosters.append((kind, short, name, colour, label, keys))

ids = {k: i for i, k in enumerate(players, 1)}
for i, (kind, short, name, colour, label, keys) in enumerate(rosters, 1):
    missing = [k for k in keys if k not in ids]
    assert not missing, f"{name}: undefined {missing}"
    teams.append(dict(id=i, name=name, shortName=short, competition=kind, colour=colour,
                      squadLabel=label, playerIds=[ids[k] for k in keys]))

for line in lines[split + 1:]:
    country, grounds = line.split(": ", 1)
    for ground in grounds.split("; "):
        name, city = ground.rsplit("/", 1)
        venues.append(dict(id=len(venues) + 1, name=name, city=city, country=country))

seed = dict(version=1, players=[dict(id=ids[k], name=k.split("~")[0], role=r, hand=h)
                                for k, (r, h) in players.items()], teams=teams, venues=venues)
(HERE.parent / "app/src/main/assets/seed.json").write_text(
    json.dumps(seed, ensure_ascii=False, separators=(",", ":")))
print(len(teams), "teams", len(players), "players", len(venues), "venues",
      sum(h is None for _, h in players.values()), "without a batting hand")
for t in teams:
    if not any(seed["players"][p - 1]["role"] == "WICKETKEEPER" for p in t["playerIds"]): print("no keeper:", t["name"])
