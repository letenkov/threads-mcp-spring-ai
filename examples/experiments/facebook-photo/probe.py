"""One interactive Facebook Page photo experiment. Publishing requires --publish-test and separate interactive consent."""
import argparse
import getpass
import http.client
import json
import re
import struct
import sys
import warnings
import zlib
from urllib.parse import urlsplit

GRAPH = "graph.facebook.com"
VERSION = "/v27.0"
PNG = b"\x89PNG\r\n\x1a\n"
BOUNDARY = "ThreadsPhotoProbeBoundary"
LIMIT = 2 * 1024 * 1024


def test_card():
    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data)))

    header = struct.pack(">IIBBBBB", 640, 360, 8, 2, 0, 0, 0)
    row = b"\0" + b"\x96\x3c\xc8" * 320 + b"\x50\xdc\xad" * 320
    return PNG + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(row * 360)) + chunk(b"IEND", b"")


def multipart():
    parts = []
    for field, value in (("published", "false"), ("temporary", "true")):
        parts.append(f'--{BOUNDARY}\r\nContent-Disposition: form-data; name="{field}"\r\n\r\n{value}\r\n'.encode())
    parts.append((f'--{BOUNDARY}\r\nContent-Disposition: form-data; name="source"; '
                  'filename="probe.png"\r\nContent-Type: image/png\r\n\r\n').encode())
    return b"".join(parts) + test_card() + f"\r\n--{BOUNDARY}--\r\n".encode()


def request(host, path, headers, body=None, *, delete=False):
    # HTTPSConnection follows no redirects and does not retry POST.
    conn = http.client.HTTPSConnection(host, timeout=20)
    try:
        method = "DELETE" if delete else ("GET" if body is None else "POST")
        conn.request(method, path, body, headers)
        with conn.getresponse() as response:
            if response.status != 200:
                raise ValueError()
            data = response.read(LIMIT + 1)
            if len(data) > LIMIT:
                raise ValueError()
            return data
    finally:
        conn.close()


def anonymous_read(url, check=None, *, threads_media=False):
    domain = r"(?:fbcdn\.net|cdninstagram\.com)" if threads_media else r"fbcdn\.net"
    u = urlsplit(url)
    if (u.scheme != "https" or not re.fullmatch(r"(?:[a-zA-Z0-9-]+\.)+" + domain, u.netloc)
            or u.fragment or not u.path.startswith("/") or u.path.startswith("//")):
        return "CDN_URL_REJECTED"
    data = request(u.hostname, u.path + ("?" + u.query if u.query else ""), {})
    if check is not None:
        return check(url, data)
    if data == test_card():
        return "CDN_EXACT_MATCH"
    if data.startswith((PNG, b"\xff\xd8\xff")) or (data[:4] == b"RIFF" and data[8:12] == b"WEBP"):
        return "CDN_IMAGE_HEADER_ONLY"
    return "CDN_UNVERIFIED"


def run(page, token, confirm, container=None, save=False, publish=False):
    def graph(path, body=None):
        headers = {"Authorization": "Bearer " + token}
        if body is not None:
            headers["Content-Type"] = "multipart/form-data; boundary=" + BOUNDARY
        return json.loads(request(GRAPH, VERSION + path, headers, body))

    failure = "PAGE_CHECK_FAILED"
    try:
        if not re.fullmatch("[0-9]{1,32}", page) or not re.fullmatch("[!-~]+", token):
            return "INVALID_INPUT"
        if graph("/me?fields=id").get("id") != page:
            return "PAGE_MISMATCH"
        live = None
        if publish:
            if not container or not save:
                return "INVALID_INPUT"
            from publication import Trial
            live = Trial(page, container, confirm, anonymous_read)
            if live.receipt.exists():
                return "PREVIOUS_ATTEMPT_DO_NOT_RETRY"
        check = None
        if container is not None:
            from container_check import prepare
            check = prepare(container, confirm, request, test_card(), save, live)
            if not callable(check):
                return check
        elif save:
            from container_check import compare, inspect_card
            failure = "DECODER_UNAVAILABLE"
            if not inspect_card(test_card()).endswith(" MATCH"):
                return failure
            def check(url, data):
                return compare(test_card(), data)
        if save:
            print("Обе копии будут сохранены в новой личной папке ~/threads-card-…")
        if confirm(f"Страница {page}. Загрузить в Facebook один probe.png (640×360, "
                   "слева фиолетовый, справа мятный), без публикации, и проверить доступ "
                   "по CDN-ссылке без токена? Введите UPLOAD для согласия: ") != "UPLOAD":
            return "CANCELLED"
        failure = "UPLOAD_UNCONFIRMED_DO_NOT_RETRY"
        photo = graph("/" + page + "/photos", multipart())["id"]
        if not re.fullmatch("[0-9]{1,32}", photo):
            return failure
        failure = "UPLOADED_METADATA_UNAVAILABLE"
        images = graph("/" + photo + "?fields=images").get("images")
        if not images:
            return failure
        failure = "UPLOADED_CDN_READ_FAILED"
        if live:
            def delete_copy():
                return json.loads(request(GRAPH, VERSION + "/" + photo,
                                          {"Authorization": "Bearer " + token}, delete=True))
            live.photo = photo
            live.delete_copy = delete_copy
        return anonymous_read(images[0]["source"], check)
    except (Exception, KeyboardInterrupt):
        return failure


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--page", help="Expected numeric Page ID. Omit for offline mode.")
    parser.add_argument("--container", metavar="USERNAME", help="Check an unpublished Threads container using Desktop credentials.")
    parser.add_argument("--compare", action="store_true", help="Save the original and the exact CDN response locally.")
    parser.add_argument("--publish-test", action="store_true", help="Offer one REAL image post and optional Facebook cleanup.")
    parser.add_argument("--recheck", metavar="USERNAME", help="Only read the previously confirmed post.")
    args = parser.parse_args()
    if args.recheck is not None:
        if args.page or args.container or args.compare or args.publish_test or not sys.stdin.isatty():
            parser.error("--recheck runs alone in an interactive terminal")
        from publication import Trial
        from container_check import prepare
        trial = Trial(None, args.recheck, input, anonymous_read)
        result = prepare(args.recheck, input, request, test_card(), live=trial, verify_only=True)
        print(result)
        sys.exit(0 if result == "POST_MATCH" else 1)
    if args.publish_test and not (args.container and args.compare):
        parser.error("--publish-test requires --container and --compare")
    if (args.container is not None or args.compare) and args.page is None:
        parser.error("--compare and --container require --page")
    if args.page is None:
        print("OFFLINE: synthetic PNG 640x360,", len(test_card()), "bytes")
    else:
        if not sys.stdin.isatty():
            sys.exit("INTERACTIVE_TERMINAL_REQUIRED")
        warnings.simplefilter("error", getpass.GetPassWarning)
        try:
            secret = getpass.getpass("Facebook Page Access Token (ввод скрыт): ")
        except (EOFError, KeyboardInterrupt, getpass.GetPassWarning):
            sys.exit("CANCELLED")
        result = run(args.page, secret, input, args.container, args.compare, args.publish_test)
        print(result)
        sys.exit(0 if result in ("CDN_EXACT_MATCH", "CDN_IMAGE_HEADER_ONLY", "CONTAINER_FINISHED", "CARD_MATCH", "POST_MATCH_SOURCE_RETAINED",
                                   "POST_MATCH_AFTER_DELETE") else 1)
