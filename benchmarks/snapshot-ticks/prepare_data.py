#!/usr/bin/env python3
"""Create a deterministic guild JSON workload from the released 3.5.7.3 fixture."""

import argparse
import json
from pathlib import Path
import uuid


parser = argparse.ArgumentParser()
parser.add_argument("guild_dir", type=Path)
parser.add_argument("fixture", type=Path)
parser.add_argument("--count", type=int, default=1000)
args = parser.parse_args()
args.guild_dir.mkdir(parents=True, exist_ok=True)
template = json.loads(args.fixture.read_text())

for index in range(args.count):
    guild = json.loads(json.dumps(template))
    guild_id = uuid.uuid5(uuid.NAMESPACE_DNS, "guilds-tick-bench-" + str(index))
    player_id = uuid.uuid5(uuid.NAMESPACE_DNS, "guilds-tick-bench-player-" + str(index))
    guild["id"] = str(guild_id)
    guild["name"] = "BenchGuild" + str(index)
    guild["tier"] = {"level": 1}
    guild["vaults"] = []
    guild["guildMaster"] = dict(guild["guildMaster"], uuid=str(player_id), role={"level": 0})
    guild["members"] = [dict(guild["members"][0], uuid=str(player_id), role={"level": 0})]
    (args.guild_dir / (str(guild_id) + ".json")).write_text(json.dumps(guild, separators=(",", ":")))
