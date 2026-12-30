#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
v=$(sed -n "1s/.* versionName='\([^']*\)'.*/\1/p" build/badging.txt)
[[ $v =~ ^[0-9]+(\.[0-9]+){1,2}$ ]]
gh api "repos/$GITHUB_REPOSITORY/releases?per_page=100" --paginate \
  --jq '.[] | select(.draft == false and .prerelease == false) | .tag_name' > build/releases.txt
if grep -Fxq "v$v" build/releases.txt; then
  echo "Already released v$v. Build and tests complete."
  echo "publish=false" >> "$GITHUB_OUTPUT"
  exit 0
fi
test -s "docs/v$v.md"
previous=""
if [[ -s build/releases.txt ]]; then
  tag=$(sort -V build/releases.txt | tail -n1)
  [[ $tag =~ ^v[0-9]+(\.[0-9]+){1,2}$ ]]
  [[ $(printf '%s\n' "$tag" "v$v" | sort -V | tail -n1) == "v$v" ]]
  previous="build/previous.apk"
  gh release download "$tag" --pattern "JingJie-${tag#v}-arm64.apk" --output "$previous"
else
  # Only 6.9 may start from the audited 6.8 baseline in scripts/sign.sh.
  [[ "$v" == '6.9' ]]
fi
echo "PRIOR=$previous" >> "$GITHUB_ENV"
echo "VERSION=$v" >> "$GITHUB_ENV"
echo "publish=true" >> "$GITHUB_OUTPUT"
