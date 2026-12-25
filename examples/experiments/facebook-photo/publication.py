"""One real, explicitly approved post. Only the current run's temporary photo can be deleted."""
import os
from pathlib import Path
import re
import stat
from urllib.parse import urlencode


class Trial:
    def __init__(self, page, username, confirm, read):
        self.page = page
        self.username = username
        self.confirm = confirm
        self.read = read
        self.receipt = Path.home() / (".threads-card-" + username.lower() + ".receipt")

    def verify(self, threads, post, inspect):
        item = threads("/" + post + "?fields=id,username,media_type,media_url")
        if (item.get("id") != post or item.get("username") != self.username
                or item.get("media_type") != "IMAGE"):
            return False
        report = self.read(item["media_url"], lambda _, data: inspect(data), threads_media=True)
        print("Threads:", report, flush=True)
        return report.endswith(" MATCH")

    def recheck(self, threads, inspect):
        try:
            fd = os.open(self.receipt, os.O_RDONLY | os.O_NONBLOCK | os.O_NOFOLLOW)
            with os.fdopen(fd, "rb") as stream:
                info = os.fstat(fd)
                if (not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid()
                        or info.st_mode & 0o077 or info.st_size > 128):
                    return "INVALID_RECEIPT"
                match = re.fullmatch(rb"container=[0-9]{1,32}\npost=([0-9]{1,32})\n(palette=purple-mint\n)?", stream.read(129))
                if not match:
                    return "NO_CONFIRMED_POST"
            if self.verify(threads, match[1].decode("ascii"), lambda data: inspect(data, legacy=match[2] is None)):
                return "POST_MATCH"
        except (Exception, KeyboardInterrupt):
            pass
        return "READ_UNVERIFIED"

    def finish(self, threads, owner, cid, directory, inspect):
        failure = "PUBLISH_NOT_STARTED"
        try:
            print("CONTAINER_FINISHED", flush=True)
            print("Проверьте файл facebook.jpg или facebook.png в", directory)
            if self.confirm(f"РЕАЛЬНАЯ ПУБЛИКАЦИЯ от @{self.username}. Один пост в Threads, "
                            f"без подписи, 640×360, слева фиолетовый, справа мятный. "
                            f"Контейнер {cid}. Для публикации сейчас введите PUBLISH: ") != "PUBLISH":
                return "PUBLISH_CANCELLED"
            profile = threads("/me?fields=id,username")
            if profile.get("id") != owner or profile.get("username") != self.username:
                return "THREADS_PROFILE_MISMATCH"
            if threads("/" + cid + "?fields=status").get("status") != "FINISHED":
                return "CONTAINER_NOT_READY"
            # Reserve the one live attempt before POST, including across concurrent processes.
            try:
                fd = os.open(self.receipt, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
            except FileExistsError:
                return "PREVIOUS_ATTEMPT_DO_NOT_RETRY"
            with os.fdopen(fd, "w") as log:
                log.write("container=" + cid + "\n")
                log.flush()
                os.fsync(log.fileno())
                failure = "PUBLISH_UNKNOWN_DO_NOT_RETRY"
                post = threads("/me/threads_publish", urlencode({"creation_id": cid}).encode("ascii"))["id"]
                if not re.fullmatch("[0-9]{1,32}", post):
                    return failure
                failure = "PUBLISHED_READ_UNVERIFIED"
                print("PUBLISHED postId=" + post, flush=True)
                log.write("post=" + post + "\npalette=purple-mint\n")
                log.flush()
                os.fsync(log.fileno())
            if not self.verify(threads, post, inspect):
                return failure
            failure = "POST_MATCH_SOURCE_RETAINED"
            if self.confirm(f"Удалить только временную фотографию Facebook {self.photo} "
                            f"страницы {self.page} из этого запуска? Пост Threads останется. "
                            "Для удаления введите DELETE: ") != "DELETE":
                return failure
            failure = "PUBLISHED_DELETE_UNCONFIRMED_DO_NOT_RETRY"
            if self.delete_copy().get("success") is not True:
                return failure
            failure = "PUBLISHED_DELETE_ACK_READ_UNVERIFIED"
            print("FACEBOOK_DELETE_ACK", flush=True)
            if self.verify(threads, post, inspect):
                return "POST_MATCH_AFTER_DELETE"
            return failure
        except (Exception, KeyboardInterrupt):
            return failure
