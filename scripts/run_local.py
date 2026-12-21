#!/usr/bin/env python3
"""Launch the read-only STDIO server with the project's private .env on POSIX."""
import os
from pathlib import Path
import re
import stat
import sys

ROOT = Path(__file__).resolve().parents[1]
FIELDS = {
    "THREADS_ACCESS_TOKEN": r"[A-Za-z0-9._~+|/=-]+",
    "THREADS_USER_ID": r"[0-9]{0,32}",
    "THREADS_API_VERSION": r"v1\.0",
    "THREADS_WRITE_ENABLED": r"false",
    "THREADS_CONNECT_TIMEOUT": r"[0-9]+(?:ms|s|m)",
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
    if not settings.get("THREADS_ACCESS_TOKEN"):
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
    try:
        os.execvpe("java", ["java", "-jar", str(jar), "--spring.config.location=classpath:/application.yml"], env)
    except OSError:
        sys.exit("Cannot start Java. Check JDK 21 and PATH.")


if __name__ == "__main__":
    main()
