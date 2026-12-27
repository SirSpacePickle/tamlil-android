#!/bin/bash
# Fails if anything private is in the repository: a personal email in any commit, tag or file, or a signing key.
# It looks at every commit, so it needs the full history. It prints where the problem is, never the address itself,
# because the build log is public. Run it before pushing: bash .github/check-privacy.sh
cd "$(git rev-parse --show-toplevel)" || exit 1
owner=SirSpacePickle
email='[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}'
allowed='^([A-Za-z0-9._%+-]+@users\.noreply\.github\.com|noreply@(github|anthropic)\.com|[A-Za-z0-9._%+-]+@example\.(com|org))$'
bad=0
fail() { echo "${GITHUB_ACTIONS:+::error::}$1"; bad=1; }
private_email() { grep -oE "$email" | grep -vqE "$allowed"; }

if [ "$(git rev-parse --is-shallow-repository)" = true ]; then
  fail "Only part of the history is here, so it can't be checked"
fi

for c in $(git rev-list --all HEAD); do
  short=${c:0:7}
  for who in a c; do
    [ $who = a ] && role=author || role=committer
    name=$(git show -s --no-mailmap --format="%${who}n" "$c")
    mail=$(git show -s --no-mailmap --format="%${who}e" "$c")
    if ! grep -qE "$allowed" <<< "$mail"; then
      fail "Commit $short: the $role email is not a noreply address"
    elif [[ $mail == *"$owner@users.noreply.github.com" && $name != "$owner" ]]; then
      fail "Commit $short: the $role name is not $owner"
    fi
  done
  if git show -s --format=%B "$c" | private_email; then
    fail "Commit $short: the message contains an email address"
  fi
done

for t in $(git tag); do
  if git for-each-ref --format='%(taggeremail) %(contents)' "refs/tags/$t" | private_email; then
    fail "Tag $t contains an email address"
  fi
done

while IFS= read -r -d '' f; do
  case "$f" in
    keystore/* | *.jks | *.keystore | *.p12 | *local.properties | *passwords.properties) fail "$f must not be in the repository" ;;
  esac
  if [ -f "$f" ] && grep -ahoE "$email" -- "$f" | private_email; then
    fail "$f contains an email address"
  fi
done < <(git ls-files -z)

[ $bad = 0 ] && echo "Nothing private found in $(git rev-list --all --count HEAD) commits and $(git ls-files | wc -l) files."
exit $bad
