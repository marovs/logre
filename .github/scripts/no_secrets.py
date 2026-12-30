"""Fails if a file in git is, or holds, a key, a password or google-services.json. Never prints what it found."""

import re
import subprocess
import sys

NAMES = re.compile(
    r"(^|/)(google-services[^/]*\.json|[^/]*\.(jks|keystore|p12|pfx|pem|key|apk|aab)|(key|keystore|signing)\.properties)$",
    re.I,
)
CONTENTS = re.compile(
    rb"AIza[0-9A-Za-z_-]{35}|-----BEGIN [A-Z ]*PRIVATE KEY|\b1//0[0-9A-Za-z_-]{30}|\bya29\.[0-9A-Za-z_-]{30}"
    rb"|\b(store|key)Password\s*=?\s*\"[^\"]"
)


def problems(files, read):
    for name in files:
        if NAMES.search(name):
            yield f"{name} must never be in git"
        elif CONTENTS.search(read(name)):
            yield f"{name} holds a key or a password"


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True).stdout


if __name__ == "__main__":
    tracked = git("ls-files", "-z").decode().split("\0")[:-1]
    found = list(problems(tracked, lambda name: git("show", f":{name}")))
    for problem in found:
        print(f"::error::{problem}. It is public now, so it must also be replaced.")
    sys.exit(bool(found))
