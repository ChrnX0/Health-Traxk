"""Gives an APK that a check has built the version that is being published. Its code stays the very one that the check has tried.

    python3 tools/ci/renumber.py checked.apk out.apk 100248 build.100248+cb371bc COMMIT [--key debug.keystore]

Only the version, which Android reads in the manifest, the commit and the signature change. A longer name doesn't fit in the place of another:
android.yml builds with one that is as long as those that are published. The app asks Android for its version (Context.installed), for its code
still has that of the check. Without a key it is not signed.
"""
import argparse
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

MANIFEST, COMMIT = "AndroidManifest.xml", "META-INF/version-control-info.textproto"
# build.000000+0000000, two bytes a letter.
NAME = re.compile(rb"b\0u\0i\0l\0d\0[.]\0(?:[0-9]\0){6}[+]\0(?:[0-9a-f]\0){7}")
# In Android's binary XML: the numbers of the attributes whose names it has, in their order; the beginning of an element; android:versionCode.
NUMBERS, ELEMENT, VERSION_CODE = 0x0180, 0x0102, 0x0101021B


def numbered(manifest, code, name):
    named, found = NAME.subn(name.encode("utf-16-le"), manifest)
    if found != 1 or len(named) != len(manifest):
        sys.exit(f"The version name can't become {name}: it is there {found} times, and has to be as long as build.000000+0000000.")
    named, numbers, places = bytearray(named), (), []
    at = struct.unpack_from("<H", named, 2)[0]
    while not places and at < len(named):
        kind, header, size = struct.unpack_from("<HHI", named, at)
        if kind == NUMBERS:
            numbers = struct.unpack_from(f"<{(size - header) // 4}I", named, at + header)
        elif kind == ELEMENT:
            first, each, count = struct.unpack_from("<HHH", named, at + header + 8)
            attributes = [at + header + first + i * each for i in range(count)]
            places = [one + 16 for one in attributes if VERSION_CODE in numbers[(which := struct.unpack_from("<I", named, one + 4)[0]):which + 1]]
        at += size
    if len(places) != 1:
        sys.exit("The manifest has no version code.")
    struct.pack_into("<I", named, places[0], code)
    return bytes(named)


def contents(apk):
    with zipfile.ZipFile(apk) as packed:
        return {entry.filename: (entry.CRC, entry.file_size, entry.compress_type) for entry in packed.infolist()}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("checked", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("code", type=int)
    parser.add_argument("name")
    parser.add_argument("commit")
    parser.add_argument("--key", type=Path)
    given = parser.parse_args()
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/37.0.0"
    with tempfile.TemporaryDirectory() as folder:
        folder = Path(folder)
        apk = Path(shutil.copy(given.checked, folder / "copy.apk"))
        with zipfile.ZipFile(apk) as packed:
            changed = {MANIFEST: numbered(packed.read(MANIFEST), given.code, given.name)}
            # An APK that can be debugged doesn't have it.
            if COMMIT in packed.namelist():
                changed[COMMIT] = re.sub(rb'revision: "\w+"', f'revision: "{given.commit}"'.encode(), packed.read(COMMIT))
        for path, content in changed.items():
            (folder / path).parent.mkdir(exist_ok=True)
            (folder / path).write_bytes(content)
        # Leaves all the others as they are, compressed or not. Android wants its libraries at the beginning of a page of memory.
        subprocess.run(["zip", "-q", "-X", apk.name, *changed], cwd=folder, check=True)
        subprocess.run([tools / "zipalign", "-f", "-P", "16", "4", apk, given.out], check=True)
    before, after = contents(given.checked), contents(given.out)
    different = {path for path in before.keys() | after.keys() if before.get(path) != after.get(path)}
    if not different <= set(changed):
        sys.exit(f"Something else changed: {sorted(different - set(changed))}")
    if given.key:
        # As Gradle signs: from Android 7 on, the second scheme is enough.
        subprocess.run([tools / "apksigner", "sign", "--ks", given.key, "--ks-pass", "pass:android", "--v1-signing-enabled", "false",
                        "--v3-signing-enabled", "false", "--v4-signing-enabled", "false", given.out], check=True)


if __name__ == "__main__":
    main()
