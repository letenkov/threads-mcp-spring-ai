"""Compare the same counter through two STDIO clients on the isolated lab."""
import json
from pathlib import Path
import subprocess
import signal
import time
from urllib.parse import urlencode

ROOT = Path(__file__).resolve().parent
QUERY = 'threads_mcp_http_requests_total{job="threads-lab",result="4xx"}'
COMPOSE = ['docker', 'compose']


def rpc(number, method, **params):
    msg = dict(jsonrpc="2.0", method=method, params=params)
    if number:
        msg["id"] = number
    return json.dumps(msg) + "\n"


def query(service, name, args):
    messages = [
        rpc(1, "initialize", protocolVersion="2025-06-18", capabilities={},
            clientInfo={"name": "threads-lab", "version": "1"}),
        rpc(None, "notifications/initialized"),
        rpc(2, "tools/list"),
        rpc(3, "tools/call", name=name, arguments=args),
    ]
    with subprocess.Popen(COMPOSE + ["run", "--rm", "--no-deps", "-T", service],
                          cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as proc:
        for i, message in enumerate(messages):
            proc.stdin.write(message)
            proc.stdin.flush()
            if i == 1:
                continue
            for line in proc.stdout:
                response = json.loads(line)
                if response.get("id") == json.loads(message)["id"]:
                    break
            else:
                raise RuntimeError(f"{service} stopped")
            if "result" not in response:
                raise RuntimeError(response.get("error"))
            result = response["result"]
            if i == 2:
                names = [tool["name"] for tool in result["tools"]]
                if name not in names:
                    raise RuntimeError(names)
                allowed = {
                    "prom-agent": {"health_check", "execute_query", "execute_range_query",
                                   "list_metrics", "get_metric_metadata", "get_targets"},
                    "grafana-agent": {"list_prometheus_label_names", "list_prometheus_label_values",
                                      "list_prometheus_metric_metadata", "list_prometheus_metric_names",
                                      "query_prometheus", "query_prometheus_histogram"},
                }
                if set(names) != allowed[service] or result.get("nextCursor"):
                    raise RuntimeError(names)
                print(service, len(names), "tools", flush=True)
        if result.get("isError"):
            raise RuntimeError(result["content"])
        return result


def local(*args):
    return subprocess.run(COMPOSE + ["exec", "-T", "prometheus", "wget", *args],
                          cwd=ROOT, timeout=6, capture_output=True, text=True)


def sample(expr):
    url = "http://127.0.0.1:9090/api/v1/query?" + urlencode({"query": expr})
    data = local("-qO-", url)
    if data.returncode:
        return None
    rows = json.loads(data.stdout)["data"]["result"]
    return float(rows[0]["value"][1]) if len(rows) == 1 else None


def counter():
    # Prometheus may retain a series from the previous JVM for the lookback window.
    # Only use a counter from the same scrape as the current healthy target.
    up = 'up{job="threads-lab"}'
    expr = (f'({QUERY} and on(job, instance) (timestamp({QUERY}) == on(job, instance) timestamp({up}))) '
            f'or on(job, instance) (0 * ({up} == 1))')
    return sample(expr)


def baseline():
    first = None
    for _ in range(30):
        current = sample('timestamp(up{job="threads-lab"}) and (up{job="threads-lab"} == 1)')
        if first is None:
            first = current
        elif current is not None and current > first:
            value = counter()
            if value is not None:
                return int(value)
        time.sleep(1)
    raise RuntimeError("No fresh successful scrape from the lab")


def main():
    before = baseline()
    response = local("-S", "-O", "/dev/null", "http://127.0.0.1:8080/mcp")
    if "HTTP/1.1 401" not in response.stderr:
        raise RuntimeError("Expected HTTP 401 from the lab")
    for _ in range(20):
        if counter() == before + 1:
            break
        time.sleep(1)
    else:
        raise RuntimeError("Prometheus did not observe the expected increment")
    direct = query("prom-agent", "execute_query", {"query": QUERY})["structuredContent"]["result"]
    via = query("grafana-agent", "query_prometheus",
                {"datasourceUid": "threads", "expr": QUERY, "queryType": "instant"})["structuredContent"]["data"]
    for rows in [direct, via]:
        if len(rows) != 1 or int(rows[0]["value"][1]) != before + 1:
            raise RuntimeError("Unexpected counter value")
    if direct[0]["metric"] != via[0]["metric"]:
        raise RuntimeError("Series labels differ")
    print(f"PASS both MCP servers observed {QUERY} = {before + 1}")


if __name__ == "__main__":
    signal.alarm(90)
    main()
