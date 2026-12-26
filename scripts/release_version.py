"""Version rules shared by CI, documentation checks and plugin packaging."""
import re

STABLE_VERSION = r"[0-9]+\.[0-9]+\.[0-9]+"
STABLE_TAG = "v" + STABLE_VERSION
PROJECT_VERSION = STABLE_VERSION + r"(?:-SNAPSHOT)?"


def matches_release(version, tag):
    return tag == "v" + version and re.fullmatch(STABLE_TAG, tag) is not None
