"""Seven versions out of one APK, and what the publication would tell the installed apps of each. Only for this trial.

    python3 trial/prepare.py app-published.apk VERSIONS --key app/debug.keystore
"""
import argparse
import json
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(HERE / "tools/ci"))
from update_info import commits  # noqa: E402

SERVER = "http://10.0.2.2:8000/"
COUNT = 7


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("into", type=Path)
    parser.add_argument("--key", type=Path, required=True)
    given = parser.parse_args()
    given.into.mkdir(parents=True, exist_ok=True)
    main_ = subprocess.run(["git", "rev-parse", "origin/main"], check=True, capture_output=True, text=True).stdout.strip()
    told = [one["id"] for one in commits(main_) if "text" in one]
    # The oldest first, each of them with something new over the one before.
    chosen = told[0:COUNT * 2:2][::-1]
    print("versions of", chosen)
    for number, short in enumerate(chosen, start=100_001):
        commit = subprocess.run(["git", "rev-parse", short], check=True, capture_output=True, text=True).stdout.strip()
        name, folder = f"build.{number}+{short}", given.into / f"debug-{commit}"
        folder.mkdir()
        apk = folder / "Health-Traxk-debug.apk"
        subprocess.run([sys.executable, HERE / "tools/ci/renumber.py", given.apk, apk, str(number), name, commit, "--key", given.key], check=True)
        said = subprocess.run([sys.executable, HERE / "tools/ci/update_info.py", apk, str(number), name, commit], check=True, capture_output=True, text=True).stdout
        info = json.loads(said)
        info["url"] = f"{SERVER}{folder.name}/{apk.name}"
        (given.into / f"{number}.json").write_text(json.dumps(info, ensure_ascii=False), encoding="utf-8")
        print(number, name, info["size"], "bytes,", len(info["commits"]), "commits, the newest:", info["commits"][0], flush=True)


if __name__ == "__main__":
    main()
