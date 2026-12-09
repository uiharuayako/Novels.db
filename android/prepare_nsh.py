"""Prepare the pinned Native Shell Android SDK and compile the bundled UI."""

import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
import zipfile

VERSION = "0.8.1"
RELEASE = f"https://github.com/longbridge/nsh/releases/download/v{VERSION}"
ANDROID = ("nsh-embed-android.zip", "f507c3695f00cbfbdecf0341a8e6212648d0097722378b37841d59dfcf40e93e")
CLI = {
    ("Windows", "x86_64"): ("nsh-windows-x86_64.zip", "8f9f818b5fa36c576adc910689842fe241c919b59fe4fff51d45caacda79d274"),
    ("Windows", "arm64"): ("nsh-windows-arm64.zip", "0ba46ef7462fd21d5492fd21f31f64c37d0a15e9b0cb5eeab748feac981f36ea"),
    ("Linux", "x86_64"): ("nsh-linux-x86_64.tar.gz", "3c75ac3c33a3e1b589a920e7c13899b412e403387e4882f9ebca5d73a144b076"),
    ("Linux", "arm64"): ("nsh-linux-arm64.tar.gz", "abce29ca4316c14785978327860d378a9e44701bb3c91d1468073841166ba63e"),
    ("Darwin", "x86_64"): ("nsh-macos-x86_64.tar.gz", "a33ea6be3e9bfbdc15506d17cd7502d9b95a8c6df77be1808e84311c09f59b6d"),
    ("Darwin", "arm64"): ("nsh-macos-arm64.tar.gz", "9ecbf28fb7ecca8793c07adda622df5aaed51bf16bdd148c98738750f2f12c55"),
}


def verify(path, expected):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
    if digest.hexdigest() != expected:
        raise SystemExit(f"NSH checksum mismatch for {path}. Remove it and run the build again.")


def archive(cache, asset):
    name, digest = asset
    path = cache / name
    if not path.exists():
        with tempfile.TemporaryDirectory(dir=cache) as temporary:
            download = Path(temporary) / name
            print(f"Downloading Native Shell {VERSION}: {name}", flush=True)
            with urllib.request.urlopen(f"{RELEASE}/{name}", timeout=120) as response, download.open("wb") as target:
                shutil.copyfileobj(response, target)
            verify(download, digest)
            download.replace(path)
    else:
        verify(path, digest)
    return path


def extract(path, files):
    if path.suffix == ".zip":
        package = zipfile.ZipFile(path)
        read_file = package.open
    else:
        package = tarfile.open(path, "r:gz")
        read_file = package.extractfile
    with package:
        for member, destination in files.items():
            with read_file(member) as source, destination.open("wb") as target:
                shutil.copyfileobj(source, target)


def main():
    root = Path(__file__).resolve().parent
    output = Path(sys.argv[1])
    cache = root / ".gradle" / "novels-nsh" / f"v{VERSION}"
    cache.mkdir(parents=True, exist_ok=True)
    assets = output / "assets"
    assets.mkdir(parents=True, exist_ok=True)

    system = platform.system()
    cpu = platform.machine().lower()
    arch = {"amd64": "x86_64", "aarch64": "arm64"}.get(cpu, cpu)
    if (system, arch) not in CLI:
        raise SystemExit(f"No official Native Shell {VERSION} CLI for {system}/{cpu}.")
    executable = "nsh.exe" if system == "Windows" else "nsh"
    cli = cache / executable
    extract(archive(cache, CLI[system, arch]), {
        f"nsh/bin/{executable}": cli,
        "nsh/LICENSE-APACHE": assets / "NSH-LICENSE-APACHE",
    })
    if os.name != "nt":
        cli.chmod(0o755)
    extract(archive(cache, ANDROID), {"nsh-embed-android/nsh.aar": output / "nsh.aar"})
    bundle = assets / "nsh"
    if bundle.resolve().parent != assets.resolve():
        raise SystemExit(f'Unexpected Native Shell bundle path: {bundle}')
    if bundle.exists():
        shutil.rmtree(bundle)
    subprocess.run([cli, "build", root.parent / "native-shell", "--release", "--out", bundle], check=True)


if __name__ == "__main__":
    main()
