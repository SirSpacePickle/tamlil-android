#!/bin/bash
# Prints the CHANGELOG.md section of one version, without its heading. Fails if it is missing or empty.
# Usage: bash .github/changelog-section.sh 1.12.4
section=$(awk -v v="$1" '/^## /{on = ($2 == v); next} on' "$(dirname "$0")/../CHANGELOG.md" | sed '/./,$!d')
[ -n "$section" ] && printf '%s\n' "$section"
