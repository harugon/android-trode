#!/usr/bin/env python3
"""release ブランチからの配信で使う版の名前と、Firebase のアプリ ID を取り出す。

使い方:
  distribute_meta.py version --run 12
  distribute_meta.py app-id --google-services app/google-services.json
  distribute_meta.py check-apk --apk path/to.apk
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

PACKAGE_NAME = "com.harugon.trode"


class MetaError(Exception):
    pass


def parse_run(value: str) -> int:
    if not value.isdigit() or int(value) <= 0:
        raise MetaError(f"run number must be a positive integer, got {value!r}")
    return int(value)


def version_name(run: int) -> str:
    return f"0.1.{run}"


def tag_name(run: int) -> str:
    return f"v{version_name(run)}"


def asset_name(run: int) -> str:
    return f"Trode-{version_name(run)}.apk"


def firebase_app_id(path: Path, package_name: str = PACKAGE_NAME) -> str:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as e:
        raise MetaError("google-services.json could not be read") from e
    for client in data.get("client") or []:
        info = (client.get("client_info") or {}).get("android_client_info") or {}
        if info.get("package_name") == package_name:
            app_id = (client.get("client_info") or {}).get("mobilesdk_app_id")
            if isinstance(app_id, str) and app_id:
                return app_id
    raise MetaError(f"google-services.json has no Android app for {package_name}")


def check_apk(path: Path) -> None:
    if not path.is_file() or path.stat().st_size <= 0:
        raise MetaError(f"APK is missing: {path}")
    with path.open("rb") as f:
        magic = f.read(2)
    if magic != b"PK":
        raise MetaError("file is not an APK")


def cmd_version(a: argparse.Namespace) -> None:
    run = parse_run(a.run)
    print(version_name(run))
    print(tag_name(run))
    print(asset_name(run))


def cmd_app_id(a: argparse.Namespace) -> None:
    print(firebase_app_id(Path(a.google_services)))


def cmd_check_apk(a: argparse.Namespace) -> None:
    check_apk(Path(a.apk))


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    v = sub.add_parser("version")
    v.add_argument("--run", required=True)
    v.set_defaults(func=cmd_version)
    i = sub.add_parser("app-id")
    i.add_argument("--google-services", required=True)
    i.set_defaults(func=cmd_app_id)
    c = sub.add_parser("check-apk")
    c.add_argument("--apk", required=True)
    c.set_defaults(func=cmd_check_apk)
    a = p.parse_args(argv)
    try:
        a.func(a)
    except MetaError as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
