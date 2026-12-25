"""Opt-in unpublished Threads container check for the synthetic card only."""
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import tempfile
import time
from urllib.parse import urlencode


def inspect_card(data, *, legacy=False):
    result = subprocess.run(
        ["java", "-Djava.awt.headless=true", "-Xmx96m", str(Path(__file__).with_name("CheckCard.java")),
         "legacy" if legacy else "current"],
        input=data, capture_output=True, timeout=20,
        env={k: os.environ[k] for k in ("PATH", "JAVA_HOME", "HOME") if k in os.environ})
    return result.stdout.decode("ascii").strip() if result.returncode == 0 else "DECODE_FAILED"


def save_pair(original, data, report):
    directory = Path(tempfile.mkdtemp(prefix="threads-card-", dir=Path.home()))
    extension = {"JPEG": "jpg", "PNG": "png"}.get(report.split(" ")[0], "bin")
    for filename, image in (("original.png", original), ("facebook." + extension, data)):
        with (directory / filename).open("xb") as target:
            target.write(image)
    print("Сравнение:", directory, flush=True)
    return directory


def compare(original, data):
    report = inspect_card(data)
    print(report, flush=True)
    save_pair(original, data, report)
    return "CARD_MATCH" if report.endswith(" MATCH") else "CARD_NOT_VERIFIED"


def read_desktop():
    directory = Path.home() / ".threads-mcp"
    flags = os.O_RDONLY | os.O_NOFOLLOW
    with_dir = os.open(directory, flags | os.O_DIRECTORY)
    try:
        info = os.fstat(with_dir)
        if info.st_uid != os.getuid() or info.st_mode & 0o077:
            raise ValueError()
        fd = os.open("token.json", flags | os.O_NONBLOCK, dir_fd=with_dir)
    finally:
        os.close(with_dir)
    with os.fdopen(fd, "rb") as stream:
        info = os.fstat(stream.fileno())
        if (not stat.S_ISREG(info.st_mode) or info.st_nlink != 1
                or info.st_uid != os.getuid() or info.st_mode & 0o077):
            raise ValueError()
        record = json.loads(stream.read(65536))
    if (record["version"] not in (1, 2) or not re.fullmatch("[0-9]{1,32}", record["ownerId"])
            or not re.fullmatch("[!-~]+", record["token"])):
        raise ValueError()
    return record["ownerId"], record["token"]


def prepare(username, confirm, request, original, save=False, live=None, verify_only=False):
    if not re.fullmatch("[A-Za-z0-9_.]{1,30}", username):
        return "INVALID_USERNAME"
    if confirm(f"Прочитать ~/.threads-mcp/token.json и проверить профиль @{username}? Введите READ: ") != "READ":
        return "CANCELLED"
    try:
        owner, token = read_desktop()
    except Exception:
        return "DESKTOP_TOKEN_UNAVAILABLE"

    def threads(path, body=None):
        headers = {"Authorization": "Bearer " + token}
        if body is not None:
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        return json.loads(request("graph.threads.net", "/v1.0" + path, headers, body))

    try:
        profile = threads("/me?fields=id,username")
        if profile["id"] != owner or profile["username"] != username:
            return "THREADS_PROFILE_MISMATCH"
        if not inspect_card(original).endswith(" MATCH"):
            return "DECODER_UNAVAILABLE"
    except Exception:
        return "THREADS_PREFLIGHT_FAILED"

    if verify_only:
        return live.recheck(threads, inspect_card)

    def check(url, data):
        try:
            report = inspect_card(data)
        except Exception:
            return "DECODE_FAILED"
        print(report, flush=True)
        if save:
            try:
                directory = save_pair(original, data, report)
            except OSError:
                return "SAVE_FAILED"
        if not report.endswith(" MATCH"):
            return "CARD_NOT_VERIFIED"
        if confirm(f"@{username} · Создать один контейнер IMAGE по проверенной ссылке "
                   "на фиолетово-мятный тест 640×360 без подписи и публикации? Введите CREATE: ") != "CREATE":
            return "CONTAINER_CANCELLED"
        body = urlencode({"media_type": "IMAGE", "image_url": url}).encode("ascii")
        failure = "CONTAINER_UNCONFIRMED_DO_NOT_RETRY"
        try:
            cid = threads("/me/threads", body)["id"]
            if not re.fullmatch("[0-9]{1,32}", cid):
                return failure
            failure = "CONTAINER_STATUS_UNKNOWN_DO_NOT_RETRY"
            for attempt in range(12):
                if attempt:
                    time.sleep(5)
                status = threads("/" + cid + "?fields=status")["status"]
                if status == "FINISHED" and live is not None:
                    return live.finish(threads, owner, cid, directory, inspect_card)
                if status in ("FINISHED", "ERROR", "EXPIRED", "PUBLISHED"):
                    return "CONTAINER_" + status
                if status != "IN_PROGRESS":
                    return failure
            return "CONTAINER_STILL_PROCESSING"
        except (Exception, KeyboardInterrupt):
            return failure

    return check
