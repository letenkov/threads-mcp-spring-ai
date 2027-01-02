#!/usr/bin/env python3
"""Launch default or an explicit local profile. Use --env-file for legacy .env."""
from email.parser import BytesHeaderParser
from zipfile import BadZipFile, ZipFile
from zlib import error as ZlibError
import json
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
    "THREADS_TRENDING_ENABLED": r"false|true",
    "THREADS_TRENDING_APPLICATION": r"[a-z][a-z0-9_]{0,31}",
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


NAME = re.compile(r"[a-z][a-z0-9_]{0,31}")
PROFILE_KEYS = {"userId", "application", "trendingEnabled", "writeEnabled", "autoRefresh", "tokenMode"}


def profile_directory(name):
    if not NAME.fullmatch(name):
        raise ValueError
    directory = Path.home() / ".threads-mcp" / "profiles" / name
    if not directory.is_absolute() or ".." in directory.parts or "$" in str(directory):
        raise ValueError
    for path in [*reversed(directory.parents), directory]:
        info = path.lstat()
        sticky = info.st_uid == 0 and info.st_mode & stat.S_ISVTX
        if (not stat.S_ISDIR(info.st_mode) or info.st_uid not in (0, os.getuid())
                or (info.st_mode & 0o022 and not sticky)):
            raise ValueError
        if path in (directory, directory.parent, directory.parent.parent):
            if info.st_uid != os.getuid() or stat.S_IMODE(info.st_mode) != 0o700:
                raise ValueError
    return directory


def check_private_file(info):
    if (not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid()
            or info.st_nlink != 1 or stat.S_IMODE(info.st_mode) != 0o600):
        raise ValueError


def profile_object(pairs):
    config = dict(pairs)
    if len(config) != len(pairs) or not config.keys() <= PROFILE_KEYS:
        raise ValueError
    return config


def profile_config(directory):
    fd = os.open(directory / "config.json", os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as file:
        check_private_file(os.fstat(fd))
        raw = file.read(8193)
    if len(raw) > 8192:
        raise ValueError
    config = json.loads(raw.decode("utf-8"), object_pairs_hook=profile_object)
    if not isinstance(config, dict):
        raise ValueError
    user = config.get("userId")
    if not isinstance(user, str) or not re.fullmatch(r"[0-9]{1,32}", user):
        raise ValueError
    if "application" in config:
        app = config["application"]
        if not isinstance(app, str) or not NAME.fullmatch(app):
            raise ValueError
    if any(not isinstance(config.get(key, False), bool) for key in ("writeEnabled", "autoRefresh", "trendingEnabled")):
        raise ValueError
    if config.get("tokenMode", "managed") not in ("manual", "managed"):
        raise ValueError
    return config


def profile_settings(name):
    directory = profile_directory(name)
    config = profile_config(directory)
    prefix = "THREADS_PROFILE_" + name.upper() + "_"
    settings = {
        "THREADS_USER_ID": config["userId"],
        "THREADS_WRITE_ENABLED": str(config.get("writeEnabled", False)).lower(),
    }
    if config.get("trendingEnabled", False):
        settings["THREADS_TRENDING_ENABLED"] = "true"
        settings["THREADS_TRENDING_APPLICATION"] = config.get("application", name)
    refresh = config.get("autoRefresh", False)
    if config.get("tokenMode") == "manual":
        if refresh:
            raise ValueError
        token = os.environ.get(prefix + "ACCESS_TOKEN", "")
    else:
        store = directory / "token.json"
        settings.update(THREADS_TOKEN_MANAGEMENT_ENABLED="true", THREADS_TOKEN_STORAGE_TYPE="file",
                        THREADS_TOKEN_STORAGE_PATH=str(store), THREADS_TOKEN_AUTO_REFRESH_ENABLED=str(refresh).lower())
        try:
            info = store.lstat()
        except FileNotFoundError:
            # Only a profile-specific first import. Java verifies the owner before saving.
            token = os.environ.get(prefix + "LONG_TOKEN", "")
            settings["THREADS_TOKEN_KIND"] = "long"
            for key in ("TOKEN_ISSUED_AT", "TOKEN_EXPIRES_AT"):
                value = os.environ.get(prefix + key)
                if value is not None or refresh:
                    if not value or not re.fullmatch(FIELDS["THREADS_" + key], value):
                        raise ValueError
                    settings["THREADS_" + key] = value
        else:
            check_private_file(info)
            return settings
    if not token or not re.fullmatch(FIELDS["THREADS_ACCESS_TOKEN"], token):
        raise ValueError
    settings["THREADS_ACCESS_TOKEN"] = token
    return settings


def check_profile_jar(jar):
    # Only the main manifest section declares the launcher contract.
    with ZipFile(jar) as archive:
        path = "META-INF/MANIFEST.MF"
        if archive.namelist().count(path) != 1:
            raise ValueError
        manifest = BytesHeaderParser().parsebytes(archive.read(path))
        if manifest.defects or manifest.get_all("Threads-Profile-CLI") != ["1"]:
            raise ValueError
        if archive.testzip() is not None:
            raise ValueError


def main():
    args = sys.argv[1:]
    legacy = args == ["--env-file"]
    if os.name != "posix" or (args and not legacy and not (
            len(args) == 2 and args[0] == "--profile" and NAME.fullmatch(args[1]))):
        sys.exit("Run on macOS/Linux with optional --profile NAME or --env-file.")
    jar = ROOT / "target/threads-mcp-spring-ai.jar"
    if not jar.is_file():
        sys.exit("Build the server with ./mvnw clean verify first.")
    env = {key: os.environ[key] for key in ("PATH", "JAVA_HOME", "HOME", "LANG") if key in os.environ}
    if not legacy:
        try:
            check_profile_jar(jar)
        except (BadZipFile, OSError, KeyError, ValueError, RuntimeError, EOFError, ZlibError):
            sys.exit("Rebuild the JAR with local profile support.")
        name = args[1] if args else "default"
        prefix = "THREADS_PROFILE_" + name.upper() + "_"
        for suffix in ("ACCESS_TOKEN", "LONG_TOKEN", "TOKEN_ISSUED_AT", "TOKEN_EXPIRES_AT"):
            key = prefix + suffix
            if key in os.environ:
                env[key] = os.environ[key]
        try:
            return os.execvpe("java", ["java", "-jar", str(jar), "--profile", name], env)
        except OSError:
            sys.exit("Cannot start Java. Check JDK 21 and PATH.")
    try:
        settings = read_settings(ROOT / ".env")
    except (OSError, ValueError, RuntimeError):
        sys.exit("Check .env format, ownership and permissions (chmod 600 .env).")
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
