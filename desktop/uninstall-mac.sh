#!/usr/bin/env bash
# Remove bobo for macOS and ALL local app data/settings.
set -euo pipefail

APP="${1:-/Applications/bobo.app}"
if [[ -d "$APP" ]]; then
  echo "Removing $APP ..."
  rm -rf "$APP"
fi
if [[ -d "$HOME/Library/Application Support/bobo" ]]; then
  echo "Removing local settings: $HOME/Library/Application Support/bobo"
  rm -rf "$HOME/Library/Application Support/bobo"
fi
echo "bobo uninstalled; all local settings removed."
