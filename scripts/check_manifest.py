"""CI-only checks against the Agent Plugins 1.0.0 schema snapshots."""
import json
from pathlib import Path
import sys
from zipfile import ZipFile

import jsonschema
import yaml


def check(path):
    schemas = Path(__file__).parent / "schemas" / "1.0.0"
    with ZipFile(path) as archive:
        for kind in ("plugin", "mcp"):
            schema = json.loads((schemas / f"{kind}.schema.json").read_bytes())
            jsonschema.validate(json.loads(archive.read(f"{kind}.json")), schema)
        for name in ("check-threads-mcp", "publish-to-threads"):
            skill = archive.read(f"skills/{name}/SKILL.md").decode()
            header, body = skill.removeprefix("---\n").split("\n---\n", 1)
            fields = yaml.safe_load(header)
            if (not skill.startswith("---\n") or fields.get("name") != name
                    or not isinstance(fields.get("description"), str)
                    or not fields["description"].strip() or not body.strip()):
                raise ValueError("Invalid skill metadata or empty instructions")


if __name__ == "__main__":
    check(Path(sys.argv[1]))
