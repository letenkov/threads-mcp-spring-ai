"""Check the provisioned dashboard and every PromQL expression via Grafana Viewer."""
import json
from pathlib import Path
import subprocess
from urllib.parse import urlencode

ROOT = Path(__file__).resolve().parent


def grafana(path):
    command = ["docker", "compose", "exec", "-T", "grafana", "curl", "-fsS",
               "http://localhost:3000/api/" + path]
    return json.loads(subprocess.check_output(command, cwd=ROOT, timeout=12))


dashboard = grafana("dashboards/uid/threads-mcp")["dashboard"]
expected = json.loads((ROOT / "../../../deploy/monitoring/dashboards/threads.json").read_text())
panels = dashboard["panels"]
if [p["targets"] for p in panels] != [p["targets"] for p in expected["panels"]]:
    raise RuntimeError("Provisioned dashboard differs from local queries")
api = "datasources/proxy/uid/threads/api/v1/"
populated = 0
queries = 0
for panel in panels:
    for target in panel["targets"]:
        result = grafana(api + "query?" + urlencode({"query": target["expr"]}))
        if result["status"] != "success":
            raise RuntimeError(panel["title"])
        queries += 1
        series = result["data"]["result"]
        populated += bool(series)
        if panel["title"] == "Scrape health" and [row["value"][1] for row in series] != ["1"]:
            raise RuntimeError("Expected one healthy target")
metadata = grafana(api + "metadata")["data"]
described = {name for name, entries in metadata.items()
             if name.startswith(("process_", "threads_", "jvm_")) and entries and entries[0]["help"].strip()}
if not {"jvm_heap_used_bytes", "process_uptime_seconds", "threads_read_calls_total"} <= described:
    raise RuntimeError(sorted(described))
rules = grafana(api + "rules")["data"]["groups"]
alerts = {r["name"] for g in rules if g["name"] == "threads-mcp" for r in g["rules"] if r["health"] == "ok"}
if alerts != {"ThreadsScrapeUnavailable", "ThreadsUpstreamFailures", "ThreadsRateLimited"}:
    raise RuntimeError(sorted(alerts))
print(f"PASS {len(panels)} panels, {queries} queries, {populated} nonempty, {len(described)} HELP names, 3 rules")
