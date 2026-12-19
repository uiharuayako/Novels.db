"""Compare the checked-out version with the base of a push or pull request."""

import os
from pathlib import Path
import re
import subprocess
import sys


def read_version(component, text):
    code = None
    if component == "android":
        name = re.search(r"""(?m)^\s*versionName\s+['"]([^'"]+)['"]""", text)
        number = re.search(r"(?m)^\s*versionCode\s+([0-9]+)\s*$", text)
        if not name or not number:
            raise SystemExit("Expected versionName and versionCode in android/app/build.gradle")
        version, code = name[1], int(number[1])
    else:
        version = text.strip()
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise SystemExit(f"Expected {component} version X.Y.Z, got {version!r}")
    return version, code


def main():
    component, base = sys.argv[1:]
    path = {"web": "WEB_VERSION", "android": "android/app/build.gradle"}[component]
    version, code = read_version(component, Path(path).read_text(encoding="utf-8"))
    bumped = False
    if base == "0" * 40 or not subprocess.check_output(["git", "ls-tree", base, "--", path]):
        print(f"Initial {component} version {version}. No release.")
    else:
        previous = subprocess.check_output(["git", "show", f"{base}:{path}"], encoding="utf-8")
        old, old_code = read_version(component, previous)
        print(f"{component} version: {old} -> {version}")
        before = tuple(map(int, old.split(".")))
        after = tuple(map(int, version.split(".")))
        bumped = after > before
        if after < before:
            raise SystemExit(f"{component} version cannot decrease")
        if component == "android" and (code < old_code or (bumped and code == old_code)):
            raise SystemExit(f"Increase versionCode when releasing Android ({old_code} -> {code})")

    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        print(f"version={version}", file=output)
        print(f"bumped={str(bumped).lower()}", file=output)
        if code is not None:
            print(f"code={code}", file=output)


if __name__ == "__main__":
    main()
