#!/usr/bin/env python3
"""Launch the STDIO server with the project's private .env on POSIX."""
import os
from pathlib import Path
import re
import stat
import sys

ROOT = Path(__file__).resolve().parents[1]
FIELDS = {
    "THREADS_ACCESS_TOKEN": r"[A-Za-z0-9._~+|/=-]*",
    "THREADS_TOKEN_MANAGEMENT_ENABLED": r"false|true",
    "THREADS_TOKEN_SHARED_ENABLED": r"false|true",
    "THREADS_TOKEN_AUTO_REFRESH_ENABLED": r"false|true",
    "THREADS_TOKEN_STORAGE_TYPE": r"environment|file",
    "THREADS_TOKEN_STORAGE_PATH": r"/[^\x00-\x1f$]*",
    "THREADS_TOKEN_KIND": r"unknown|short|long",
    "THREADS_TOKEN_ISSUED_AT": r"[0-9T:.-]+Z",
    "THREADS_TOKEN_EXPIRES_AT": r"[0-9T:.-]+Z",
    "THREADS_TOKEN_REFRESH_THRESHOLD_DAYS": r"[1-9][0-9]*",
    "THREADS_TOKEN_REFRESH_CHECK_INTERVAL": r"P[0-9DTHMS.]+",
    "THREADS_TOKEN_WARNING_INTERVALS": r"P[0-9DTHMS.]+(?:,P[0-9DTHMS.]+)*",
    "THREADS_USER_ID": r"[0-9]{0,32}",
    "THREADS_API_VERSION": r"v1\.0",
    "THREADS_WRITE_ENABLED": r"false|true",
    "THREADS_CONNECT_TIMEOUT": r"[0-9]+(?:ms|s|m)",
    "THREADS_LOOP_THRESHOLD": r"[2-9]|[1-9][0-9]|100",
    "THREADS_LOOP_WINDOW": r"[1-9][0-9]*(?:ms|s|m|h)",
    "THREADS_LOOP_BLOCK": r"[1-9][0-9]*(?:ms|s|m|h)",
    "THREADS_READ_TIMEOUT": r"[0-9]+(?:ms|s|m)",
}


def read_settings(path):
    settings = {}
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, encoding="utf-8") as file:
        info = os.fstat(fd)
        if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077:
            raise ValueError("Expected a private file owned by the current user")
        for raw in file:
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            key, sep, value = line.partition("=")
            if key not in FIELDS or not sep or key in settings:
                raise ValueError("Unknown or duplicate setting")
            if len(value) >= 2 and value[0] in ("'", '"') and value[-1] == value[0]:
                value = value[1:-1]
            if not re.fullmatch(FIELDS[key], value):
                raise ValueError("Invalid setting")
            settings[key] = value
    if settings.get("THREADS_TOKEN_SHARED_ENABLED") == "true":
        if (settings.get("THREADS_TOKEN_MANAGEMENT_ENABLED") != "true"
                or settings.get("THREADS_TOKEN_AUTO_REFRESH_ENABLED") != "true"
                or settings.get("THREADS_WRITE_ENABLED") == "true"
                or settings.get("THREADS_TOKEN_KIND") == "short" or settings.get("THREADS_ACCESS_TOKEN")):
            raise ValueError("Shared tokens require read-only managed STDIO without bootstrap")
    if settings.get("THREADS_TOKEN_MANAGEMENT_ENABLED") == "true":
        if (not settings.get("THREADS_USER_ID") or settings.get("THREADS_TOKEN_STORAGE_TYPE") != "file"
                or not settings.get("THREADS_TOKEN_STORAGE_PATH")):
            raise ValueError("Managed tokens require an account and private file storage")
    elif not settings.get("THREADS_ACCESS_TOKEN"):
        raise ValueError("Missing token")
    return settings


def main():
    if os.name != "posix" or len(sys.argv) != 1:
        sys.exit("Run on macOS/Linux without arguments.")
    jar = ROOT / "target/threads-mcp-spring-ai.jar"
    if not jar.is_file():
        sys.exit("Build the server with ./mvnw clean verify first.")
    try:
        settings = read_settings(ROOT / ".env")
    except (OSError, ValueError):
        sys.exit("Check .env format, ownership and permissions (chmod 600 .env).")
    env = {key: os.environ[key] for key in ("PATH", "JAVA_HOME", "HOME", "LANG") if key in os.environ}
    env.update(settings)
    # Bootstrap only. The app secret is never read from the token file or .env.
    if (settings.get("THREADS_TOKEN_MANAGEMENT_ENABLED") == "true"
            and settings.get("THREADS_TOKEN_KIND") == "short" and settings.get("THREADS_ACCESS_TOKEN")
            and "THREADS_APP_SECRET" in os.environ):
        env["THREADS_APP_SECRET"] = os.environ["THREADS_APP_SECRET"]
    try:
        os.execvpe("java", ["java", "-jar", str(jar), "--spring.config.location=classpath:/application.yml"], env)
    except OSError:
        sys.exit("Cannot start Java. Check JDK 21 and PATH.")


if __name__ == "__main__":
    main()
