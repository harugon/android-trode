#!/usr/bin/env bash
# 公開済みの最新リリース（Latest）の update.json を、渡されたファイルに書く。
# リリースがまだ1つもなければ空のファイルにする。取れないときや update.json がないときは失敗する
# （前回の versionCode が分からないまま、次の番号を決めないため）。
#
# 使い方: GH_TOKEN=… latest_update_json.sh OWNER/REPO OUT
set -euo pipefail
repo="$1"
out="$2"

# FSQ のデータ（fsq.yml）はプレリリースなので数えない。Latest にもならない
count=$(gh api "repos/$repo/releases?per_page=100" --jq '[.[] | select((.draft or .prerelease) | not)] | length')
if [ "$count" = 0 ]; then
  : > "$out"
  exit 0
fi
if ! gh release download --repo "$repo" --pattern update.json --output "$out" --clobber; then
  echo "::error::Could not get update.json of the latest release, so the previous versionCode is unknown" >&2
  exit 1
fi
