"""Attach one verified delta to an existing stable GitHub release, without signing keys."""

import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory

if __package__:
    from .make_delta import MAX_APK_SIZE, make_delta
else:
    from make_delta import MAX_APK_SIZE, make_delta

APK = "go-music-android.apk"


def gh(*args):
    return subprocess.check_output(["gh", "release", *args], encoding="utf-8")


def version(tag):
    if not re.fullmatch(r"v\d+(?:\.\d+){1,3}", tag, re.ASCII):
        return ()
    return tuple(map(int, tag[1:].split(".")))


def previous(tag, releases):
    return max((r["tagName"] for r in releases
                if not r["isDraft"] and not r["isPrerelease"]
                and () < version(r["tagName"]) < version(tag)), key=version, default=None)


def assets(tag):
    release = json.loads(gh("view", tag, "--json", "assets,isDraft,isPrerelease"))
    if release["isDraft"] or release["isPrerelease"]:
        raise ValueError(f"Not a published stable release: {tag}")
    return {asset["name"]: asset for asset in release["assets"]}


def download(directory, tag, asset):
    if not 0 < asset["size"] <= MAX_APK_SIZE:
        raise ValueError(f"Unexpected APK size: {tag}")
    path = directory / f"{tag}.apk"
    gh("download", tag, "--pattern", APK, "--output", str(path))
    if (path.stat().st_size != asset["size"] or
            "sha256:" + hashlib.sha256(path.read_bytes()).hexdigest() != asset["digest"]):
        raise ValueError(f"GitHub APK digest mismatch: {tag}")
    return path


def main(tag):
    if not version(tag):
        print("Skipped: not a stable version tag.")
        return
    releases = json.loads(gh("list", "--limit", "100", "--json", "tagName,isDraft,isPrerelease"))
    base = previous(tag, releases)
    if base is None:
        print("Skipped: no earlier stable release.")
        return
    current = assets(tag)
    with TemporaryDirectory() as temp:
        directory = Path(temp)
        old = download(directory, base, assets(base)[APK])
        new = download(directory, tag, current[APK])
        patch = make_delta(old, new, directory)
        if patch is None:
            print("Skipped: less than 10% savings.")
            return
        digest = "sha256:" + hashlib.sha256(patch.read_bytes()).hexdigest()
        if patch.name in current:
            if current[patch.name]["digest"] != digest:
                raise ValueError("A different patch already exists; refusing to overwrite it")
            print("Verified existing patch:", patch.name)
            return
        gh("upload", tag, str(patch))
        if assets(tag)[patch.name]["digest"] != digest:
            raise ValueError("Published patch digest mismatch")
        print(f"{base} -> {tag}: {patch.stat().st_size} bytes, {digest}")


if __name__ == "__main__":
    main(sys.argv[1])
