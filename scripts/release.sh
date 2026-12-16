#!/usr/bin/env bash
# The parts of a release that build.yml needs, kept here so they can be tried on a computer too.
#
#   release.sh plan         Prints the version to release, or nothing when this isn't a release.
#   release.sh key FOLDER   Puts the signing key in FOLDER and writes keystore.properties.
#   release.sh check APK    Fails unless APK is signed with that key.
#   release.sh notes X.Y.Z  Prints the release page's text.
#
# A release is a push to main while release-notes/ holds a version that has no tag yet, or a manual
# run of the Build workflow with a version typed in (its notes may still be in release-notes/drafts/).
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
  echo "::error title=Release::$1" >&2
  exit 1
}

tagged() { git rev-parse -q --verify "refs/tags/v$1" > /dev/null; }

notes_file() {
  local file
  for file in "release-notes/v$1.md" "release-notes/drafts/v$1.md"; do
    if [ -s "$file" ]; then echo "$file"; return; fi
  done
  fail "There are no notes for version $1. Add release-notes/v$1.md."
}

plan() {
  local version=""
  if [ "${GITHUB_EVENT_NAME:-}" = workflow_dispatch ] && [ -n "${WANTED:-}" ]; then
    version=$(tr -d '[:space:]' <<< "$WANTED"); version=${version#v}
    [ "${GITHUB_REF:-}" = refs/heads/main ] || fail "Releases are made from main; pick it as the branch."
    grep -qE '^[0-9]+\.[0-9]+\.[0-9]+$' <<< "$version" || fail "\"$WANTED\" isn't a version like 0.1.0."
    if tagged "$version"; then fail "Version $version has already been released."; fi
    notes_file "$version" > /dev/null
  elif [ "${GITHUB_EVENT_NAME:-}" = push ] && [ "${GITHUB_REF:-}" = refs/heads/main ]; then
    version=$(find release-notes -maxdepth 1 -name 'v*.md' -printf '%f\n' \
      | sed -nE 's/^v([0-9]+\.[0-9]+\.[0-9]+)\.md$/\1/p' | sort -V | tail -1)
    if [ -n "$version" ] && tagged "$version"; then version=""; fi
  fi
  echo "$version"
}

# A value as a .properties file wants it.
property() { printf '%s=%s\n' "$1" "${2//\\/\\\\}"; }

# The real key for a release. Any other build makes a throwaway one, so signing is tried every time.
key() {
  local store alias password key_password
  store="$(cd "$1" && pwd)/signing.jks"
  if [ -n "${RELEASE:-}" ]; then
    local name
    for name in KEYSTORE_BASE64 KEYSTORE_PASSWORD KEY_ALIAS; do
      [ -n "${!name:-}" ] || fail "Signing key missing: add the $name secret (README, Releases)."
    done
    # Pasting from a phone can add spaces, line breaks and invisible marks.
    password=$(printf '%s' "$KEYSTORE_PASSWORD" | LC_ALL=C tr -cd '\041-\176')
    alias=$(printf '%s' "$KEY_ALIAS" | LC_ALL=C tr -cd '\041-\176')
    key_password=$(printf '%s' "${KEY_PASSWORD:-}" | LC_ALL=C tr -cd '\041-\176')
    key_password=${key_password:-$password}
    printf '%s' "$KEYSTORE_BASE64" | LC_ALL=C tr -cd 'A-Za-z0-9+/=' | base64 -d > "$store" 2> /dev/null \
      || fail "KEYSTORE_BASE64 isn't valid base64. Paste it again from the file."
  else
    alias=throwaway
    password="throwaway\\$RANDOM=#$RANDOM"
    key_password=$password
    rm -f "$store"
    STORE_PASS=$password keytool -genkeypair -keystore "$store" -storepass:env STORE_PASS -keypass:env STORE_PASS \
      -alias "$alias" -keyalg RSA -keysize 2048 -validity 30 -dname "CN=Throwaway" > /dev/null 2>&1
  fi
  STORE_PASS=$password keytool -list -keystore "$store" -storepass:env STORE_PASS -alias "$alias" > /dev/null 2>&1 \
    || fail "The signing key doesn't open with KEYSTORE_PASSWORD and KEY_ALIAS. Check that both were pasted whole."
  {
    property storeFile "$store"
    property storePassword "$password"
    property keyAlias "$alias"
    property keyPassword "$key_password"
  } > keystore.properties
  STORE_PASS=$password keytool -exportcert -keystore "$store" -storepass:env STORE_PASS -alias "$alias" 2> /dev/null \
    | sha256sum | cut -d' ' -f1 > "$1/certificate.txt"
}

check() {
  local tool found wanted
  tool=$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -1)
  found=$("$tool" verify --print-certs "$1" | grep -m1 'SHA-256 digest' | sed 's/.*: //')
  wanted=$(cat "$RUNNER_TEMP/certificate.txt")
  [ "$found" = "$wanted" ] || fail "The APK is signed with $found instead of $wanted."
  echo "::notice title=Signing certificate (${RELEASE:+release}${RELEASE:-throwaway})::$found"
}

notes() {
  local previous
  cat "$(notes_file "$1")"
  previous=$(git tag --list 'v*' --sort=-v:refname --merged HEAD | grep -vx "v$1" | head -1 || true)
  if [ -n "$previous" ]; then
    printf '\n## Changes\n\n'
    git log --no-merges --format='- %s' "$previous..HEAD" | grep -vE '^- Release v[0-9]' || true
    printf '\n[All changes since %s](https://github.com/%s/compare/%s...v%s)\n' \
      "$previous" "${GITHUB_REPOSITORY:-jawsh207/Podcast}" "$previous" "$1"
  fi
}

"$@"
