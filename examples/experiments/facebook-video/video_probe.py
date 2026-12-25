"""A synthetic MP4, a Facebook draft and an unpublished Threads container."""
import argparse
from fractions import Fraction
import getpass
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
from urllib.parse import urlencode
import warnings

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "facebook-photo"))
import probe
from container_check import read_desktop

BOUNDARY = "ThreadsVideoExperiment"
ID = r"[0-9]{1,32}"


def tool(*args, data=None):
    return subprocess.run(args, input=data, capture_output=True, check=True, timeout=30).stdout


def clip(path, vertical=False):
    width, height, duration = (720, 1280, 15) if vertical else (640, 360, 6)
    audio = ["-an"]
    if vertical:
        # Offset AAC encoder priming (1024 samples) without an MP4 edit list.
        audio = ["-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=15,atrim=end_sample=718976,"
                 "volume=0.15,afade=t=in:d=0.1,afade=t=out:st=14.85:d=0.1",
                 "-af", "asetpts=PTS+1024", "-c:a", "aac", "-b:a", "128k", "-ac", "1"]
    tool("ffmpeg", "-v", "error", "-f", "lavfi", "-i",
         f"color=c=0x963cc8:s={width}x{height}:r=30:d={duration},"
         f"drawbox=x={width//2}:y=0:w={width//2}:h={height}:c=0x50dcad:t=fill,"
         "hflip=enable='mod(floor(t),2)'",
         *audio, "-c:v", "libx264", "-pix_fmt", "yuv420p", "-g", "30",
         "-bf", "0", "-movflags", "+faststart", "-use_editlist", "0",
         "-f", "mp4", "-n", str(path))
    return path.read_bytes()


def has_edit_list(data):
    # Inspect MP4 box headers, without searching for coincidental bytes in encoded frames.
    def boxes(start, end, parents):
        while start < end:
            if end - start < 8:
                raise ValueError()
            size = int.from_bytes(data[start:start+4], "big")
            kind = data[start+4:start+8]
            header = 8
            if size == 1:
                size = int.from_bytes(data[start+8:start+16], "big")
                header = 16
            elif size == 0:
                size = end - start
            if size < header or size > end - start:
                raise ValueError()
            if kind == parents[0] and (len(parents) == 1 or boxes(start+header, start+size, parents[1:])):
                return True
            start += size
        return False

    return boxes(0, len(data), (b"moov", b"trak", b"edts", b"elst"))


def inspect_video(data, vertical=False):
    if len(data) > probe.LIMIT or data[4:8] != b"ftyp":
        return False
    if has_edit_list(data):
        print("MP4_EDIT_LIST_PRESENT", flush=True)
    options = ["-v", "error", "-protocol_whitelist", "pipe", "-f", "mov", "-i", "pipe:0"]
    meta = json.loads(tool("ffprobe", *options, "-show_entries",
                           "stream=codec_type,codec_name,width,height,avg_frame_rate,pix_fmt,"
                           "sample_rate,channels,duration:format=duration", "-of", "json", data=data))
    streams = meta["streams"]
    videos = [s for s in streams if s["codec_type"] == "video"]
    audio = [s for s in streams if s["codec_type"] == "audio"]
    if len(videos) != 1 or len(audio) != int(vertical) or len(streams) != 1 + len(audio):
        print("STREAM_COUNT_MISMATCH", flush=True)
        return False
    video = videos[0]
    w, h = video["width"], video["height"]
    fps = float(Fraction(video["avg_frame_rate"]))
    seconds = float(meta["format"]["duration"])
    duration = 15 if vertical else 6
    ratio = 9 / 16 if vertical else 16 / 9
    if (video["codec_name"] != "h264" or video["pix_fmt"] != "yuv420p"
            or not 180 <= min(w, h) <= 720 or not 320 <= max(w, h) <= 1280
            or not 23 <= fps <= 60 or abs(w / h - ratio) > .02 or abs(seconds - duration) > .2):
        return False
    if vertical:
        track = audio[0]
        if (track["codec_name"] != "aac" or track["channels"] not in (1, 2)
                or not 8000 <= int(track["sample_rate"]) <= 48000
                or abs(float(track.get("duration", 0)) - duration) > .25):
            print("AUDIO_MISMATCH", flush=True)
            return False
        print(f"AAC {track['sample_rate']} Hz {track['channels']} ch", flush=True)
    # Sample midpoints, one 8x4 RGB frame per second. Ignore the seam.
    pixels = tool("ffmpeg", *options, "-an", "-vf", "fps=1,scale=8:4:flags=area",
                  "-frames:v", str(duration), "-pix_fmt", "rgb24", "-f", "rawvideo", "pipe:1", data=data)
    if len(pixels) != duration * 8 * 4 * 3:
        return False
    for frame in range(duration):
        for y in range(4):
            for x in (1, 2, 5, 6):
                offset = ((frame * 4 + y) * 8 + x) * 3
                expected = (150, 60, 200) if (x < 4) != bool(frame % 2) else (80, 220, 173)
                if max(abs(a - b) for a, b in zip(pixels[offset:offset+3], expected)) > 32:
                    return False
    print(f"H.264 {w}x{h} {fps:.2f}fps {seconds:.2f}s {len(data)} bytes SAMPLE_MATCH", flush=True)
    return True


def multipart(data):
    fields = [("published", "false"), ("unpublished_content_type", "DRAFT"), ("no_story", "true")]
    prefix = "".join(f'--{BOUNDARY}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'
                     for k, v in fields)
    prefix += (f'--{BOUNDARY}\r\nContent-Disposition: form-data; name="source"; '
               'filename="test.mp4"\r\nContent-Type: video/mp4\r\n\r\n')
    return prefix.encode() + data + f"\r\n--{BOUNDARY}--\r\n".encode()


def reason_hints(reason):
    # No response excerpts. Strip links and opaque strings before classifying.
    text = re.sub(r"(?i)(?:https?://|www\.)\S+|[a-zA-Z0-9_-]{40,}", " ", reason)
    text = text.casefold()
    hints = {
        "EDIT_LIST": r"edit[ _-]?list|спис[а-я]* монтажа",
        "DOWNLOAD": r"download|fetch|retrieve|скач|получить файл",
        "FORMAT": r"codec|format|container type|кодек|формат",
        "TRANSCODE": r"transcod|encod|decod|перекод|декод|кодирован",
        "PROCESSING": r"process|обработ",
        "SOURCE_URL": r"\burl\b|unreachable|not accessible|недоступ|ссылк",
        "PERMISSION": r"permission|forbidden|not authorized|access denied|разрешен|доступ запрещ",
        "DURATION": r"duration|too short|too long|длительн|продолжительн",
        "AUDIO": r"audio|sound|звук|аудио",
        "GEOMETRY": r"aspect ratio|resolution|width|height|разрешение видео|ширин|высот",
        "SIZE": r"file size|too large|too small|размер файла",
        "BITRATE": r"bit[ _-]?rate|битрейт",
        "FRAME_RATE": r"frame[ _-]?rate|\bfps\b|частот[а-я]* кадров",
        "EXPIRED": r"expired|ист[её]к",
        "TIMEOUT": r"time[ _-]?out|timed out|тайм-аут",
        "TEMPORARY": r"try again|temporary|temporarily|позже|временн",
        "UNSUPPORTED": r"unsupported|not supported|не поддерж",
        "INTERNAL": r"internal|unknown error|внутренн|неизвестная ошибка",
        "INVALID": r"invalid|недопустим|неверн",
    }
    labels = [label for label, pattern in hints.items() if re.search(pattern, text)]
    for key, code in re.findall(r'(?<![\w])(?:error[ _-]?)?(subcode|code|код|http)[\s":=#-]+([0-9]{1,8})\b', text):
        labels.append(("CODE" if key == "код" else key.upper()) + "_" + code)
    if re.fullmatch(r"[0-9]{1,8}", text.strip()):
        labels.append("NUMERIC_" + text.strip())
    return labels[:10]


def container_status(threads, cid):
    result = threads("/" + cid + "?fields=status,error_message")
    if result.get("id", cid) != cid:
        raise ValueError()
    status = result["status"]
    if status == "ERROR":
        reason = result.get("error_message")
        if "error_message" not in result:
            print("THREADS_REASON_MISSING", flush=True)
        elif reason is None or (isinstance(reason, str) and not reason.strip()):
            print("THREADS_REASON_EMPTY", flush=True)
        elif not isinstance(reason, str):
            print("THREADS_REASON_NON_TEXT", flush=True)
        elif reason.strip() == "UNKNOWN":
            print("THREADS_REASON", "UNKNOWN", flush=True)
        elif re.fullmatch(r"[A-Z][A-Z0-9]{0,20}(?:_[A-Z0-9]{1,24}){1,8}", reason.strip()):
            print("THREADS_REASON", reason.strip(), flush=True)
        else:
            print("THREADS_REASON_FILTERED", *reason_hints(reason), flush=True)
    if status not in ("FINISHED", "ERROR", "EXPIRED", "PUBLISHED", "IN_PROGRESS"):
        raise ValueError()
    return status


def diagnose(folder, confirm):
    try:
        if not re.fullmatch(r"threads-video-[a-zA-Z0-9_-]+", folder):
            return "INVALID_FOLDER"
        root = Path.home() / folder
        path = root / "container-id.txt"
        if root.is_symlink() or path.is_symlink() or not path.is_file() or path.stat().st_size > 34:
            return "INVALID_RECEIPT"
        cid = path.read_text(encoding="ascii").strip()
        if not re.fullmatch(ID, cid):
            return "INVALID_RECEIPT"
        if confirm(f"Прочитать статус контейнера {cid} с токеном из ~/.threads-mcp/token.json? READ: ") != "READ":
            return "CANCELLED"
        _, token = read_desktop()

        def read(path):
            return json.loads(probe.request("graph.threads.net", "/v1.0" + path,
                                            {"Authorization": "Bearer " + token}))

        return "CONTAINER_" + container_status(read, cid)
    except (Exception, KeyboardInterrupt):
        return "CONTAINER_READ_FAILED"


def saved_draft(name):
    if not re.fullmatch(r"threads-video-[a-zA-Z0-9_-]+", name):
        raise ValueError()
    folder = Path.home() / name
    if folder.is_symlink() or not folder.is_dir():
        raise ValueError()

    def read_file(filename, limit):
        path = folder / filename
        if path.is_symlink() or not path.is_file() or path.stat().st_size > limit:
            raise ValueError()
        return path.read_bytes()

    vid = read_file("video-id.txt", 34).decode("ascii").strip()
    if not re.fullmatch(ID, vid):
        raise ValueError()
    return folder, vid, read_file("original.mp4", probe.LIMIT), read_file("facebook.mp4", probe.LIMIT)


def run(page, username, confirm, password, vertical=False, existing=None):
    failure = "LOCAL_VIDEO_FAILED"
    try:
        if existing is not None:
            if not vertical or not page or not username:
                return "INVALID_INPUT"
            failure = "INVALID_DRAFT_FOLDER"
            folder, vid, data, saved = saved_draft(existing)
            if (folder / "container-id.txt").exists() or (folder / "create-attempt.txt").exists():
                return "PREVIOUS_ATTEMPT_DO_NOT_RETRY"
            if not has_edit_list(saved) or not inspect_video(saved, True):
                return "SAVED_DRAFT_MISMATCH"
            failure = "LOCAL_VIDEO_FAILED"
        else:
            folder = Path(tempfile.mkdtemp(prefix="threads-video-", dir=Path.home()))
            data = clip(folder / "original.mp4", vertical)
        if not inspect_video(data, vertical) or has_edit_list(data):
            return failure
        print("Папка:", folder, flush=True)
        if page is None:
            return "OFFLINE_VIDEO_OK"
        if not re.fullmatch(ID, page) or not re.fullmatch("[A-Za-z0-9_.]{1,30}", username):
            return "INVALID_INPUT"
        failure = "PROFILE_CHECK_FAILED"
        if confirm(f"Проверить страницу {page} и @{username} через ~/.threads-mcp/token.json? READ: ") != "READ":
            return "CANCELLED"
        owner, token = read_desktop()
        fb = password("Facebook Page Access Token (ввод скрыт): ")
        if not re.fullmatch("[!-~]+", fb):
            return "INVALID_INPUT"
        auth = {"Authorization": "Bearer " + fb}

        def facebook(path):
            return json.loads(probe.request(probe.GRAPH, probe.VERSION + path, auth))

        def threads(path, body=None):
            headers = {"Authorization": "Bearer " + token}
            if body is not None:
                headers["Content-Type"] = "application/x-www-form-urlencoded"
            return json.loads(probe.request("graph.threads.net", "/v1.0" + path, headers, body))

        if facebook("/me?fields=id").get("id") != page:
            return "PAGE_MISMATCH"
        profile = threads("/me?fields=id,username")
        if profile.get("id") != owner or profile.get("username") != username:
            return "THREADS_PROFILE_MISMATCH"
        if existing is None:
            profile_label = "720×1280, 15 с, тихий тон AAC" if vertical else "640×360, 6 с, без звука"
            if confirm(f"Загрузить original.mp4 ({profile_label}, фиолетовый и мятный) в черновики "
                       f"Facebook страницы {page} и скачать с CDN без токена? "
                       "Без публикации. Черновик может остаться в Facebook. UPLOAD: ") != "UPLOAD":
                return "CANCELLED"
            failure = "UPLOAD_UNCONFIRMED_DO_NOT_RETRY"
            headers = dict(auth, **{"Content-Type": "multipart/form-data; boundary=" + BOUNDARY})
            vid = json.loads(probe.request("graph-video.facebook.com", probe.VERSION + "/" + page + "/videos",
                                           headers, multipart(data)))["id"]
            if not re.fullmatch(ID, vid):
                return failure
            failure = "DRAFT_SOURCE_UNAVAILABLE"
            (folder / "video-id.txt").write_text(vid, encoding="ascii")
            print("FACEBOOK_DRAFT_CREATED", flush=True)
        failure = "DRAFT_SOURCE_UNAVAILABLE"
        for attempt in range(24 if existing is None else 1):
            if attempt:
                time.sleep(5)
            fields = "id,source" if existing is None else "id,source,from"
            item = facebook("/" + vid + "?fields=" + fields)
            if existing is not None and (item.get("from") or {}).get("id") != page:
                return "DRAFT_OWNER_UNVERIFIED"
            if item.get("id") != vid:
                return "DRAFT_ID_MISMATCH"
            url = item.get("source")
            if url:
                break
        else:
            return failure

        failure = "DRAFT_CDN_FAILED"
        def check(_, video):
            if existing is not None:
                if video != saved:
                    return "DRAFT_BYTES_CHANGED"
                print("DRAFT_EXACT_MATCH", flush=True)
                return "VIDEO_VERIFIED"
            if not inspect_video(video, vertical):
                return "VIDEO_MISMATCH"
            (folder / "facebook.mp4").write_bytes(video)
            if has_edit_list(video):
                return "DRAFT_EDIT_LIST_UNSUPPORTED"
            return "VIDEO_VERIFIED"

        result = probe.anonymous_read(url, check)
        if result != "VIDEO_VERIFIED":
            return result
        failure = "CONTAINER_CANCELLED"
        warning = (f"ТЕСТ · Черновик {vid}, 15 с, фиолетовый и мятный, AAC. "
                   "В MP4 есть Edit List. " if existing is not None else "")
        if confirm(f"{warning}@{username} · Создать один контейнер VIDEO по ссылке на проверенный "
                   "черновик без подписи и публикации? CREATE: ") != "CREATE":
            return failure
        if existing is not None:
            failure = "ATTEMPT_RECORD_FAILED"
            try:
                with (folder / "create-attempt.txt").open("x", encoding="ascii") as marker:
                    marker.write("VIDEO\n")
            except FileExistsError:
                return "PREVIOUS_ATTEMPT_DO_NOT_RETRY"
        failure = "CONTAINER_UNCONFIRMED_DO_NOT_RETRY"
        body = urlencode({"media_type": "VIDEO", "video_url": url}).encode("ascii")
        cid = threads("/me/threads", body)["id"]
        if not re.fullmatch(ID, cid):
            return failure
        failure = "CONTAINER_STATUS_UNKNOWN_DO_NOT_RETRY"
        with (folder / "container-id.txt").open("x", encoding="ascii") as receipt:
            receipt.write(cid)
        for attempt in range(24):
            time.sleep(5)
            status = container_status(threads, cid)
            if status in ("FINISHED", "ERROR", "EXPIRED", "PUBLISHED"):
                return "CONTAINER_" + status
            if status != "IN_PROGRESS":
                return failure
        return "CONTAINER_STILL_PROCESSING"
    except (Exception, KeyboardInterrupt):
        return failure


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--page")
    parser.add_argument("--container")
    parser.add_argument("--status", metavar="FOLDER", help="One read-only GET for a saved container")
    parser.add_argument("--vertical", action="store_true", help="15 s portrait MP4 with AAC test tone")
    parser.add_argument("--test-existing-edit-list", metavar="FOLDER",
                        help="Test the saved portrait draft once despite its edit list, no upload")
    args = parser.parse_args()
    if args.test_existing_edit_list is not None and not (args.vertical and args.page and args.container):
        parser.error("--test-existing-edit-list requires --vertical, --page and --container")
    if args.status is not None:
        if args.page is not None or args.container is not None or args.vertical:
            parser.error("--status must be used alone")
        code = diagnose(args.status, input)
        print(code)
        sys.exit(0 if code.startswith("CONTAINER_") and code != "CONTAINER_READ_FAILED" else 1)
    if (args.container is None) != (args.page is None):
        parser.error("--page and --container must be used together")
    if args.page is not None and not sys.stdin.isatty():
        sys.exit("INTERACTIVE_TERMINAL_REQUIRED")
    warnings.simplefilter("error", getpass.GetPassWarning)
    code = run(args.page, args.container, input, getpass.getpass, args.vertical, args.test_existing_edit_list)
    print(code)
    sys.exit(0 if code in ("OFFLINE_VIDEO_OK", "CONTAINER_FINISHED") else 1)
