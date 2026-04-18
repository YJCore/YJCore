#!/usr/bin/env bash
set -euo pipefail

SERVER_DIR="${1:-/root/MC2}"
PLUGIN_DIR="$SERVER_DIR/plugins/YJCore"
RANK_DIR="$PLUGIN_DIR/Rank"
TMP_DIR="$(mktemp -d)"

cleanup() {
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT

if [[ ! -d "$SERVER_DIR" ]]; then
  echo "Server directory not found: $SERVER_DIR" >&2
  exit 1
fi

if [[ -d "$RANK_DIR/Ranks" ]]; then
  mkdir -p "$TMP_DIR/Rank"
  cp -a "$RANK_DIR/Ranks" "$TMP_DIR/Rank/"
  if [[ -f "$RANK_DIR/config.yml" ]]; then
    cp -a "$RANK_DIR/config.yml" "$TMP_DIR/Rank/config.yml"
  fi
  if [[ -d "$RANK_DIR/Players" ]]; then
    cp -a "$RANK_DIR/Players" "$TMP_DIR/Rank/Players"
  fi
  if [[ -f "$RANK_DIR/player-ranks.yml" ]]; then
    cp -a "$RANK_DIR/player-ranks.yml" "$TMP_DIR/Rank/player-ranks.yml"
  fi
fi

find "$SERVER_DIR" -maxdepth 1 -type d \( -name 'world*' -o -name '*_nether' -o -name '*_the_end' \) -print -exec rm -rf {} +

if [[ -d "$PLUGIN_DIR" ]]; then
  find "$PLUGIN_DIR" -mindepth 1 -maxdepth 1 ! -name 'Rank' -print -exec rm -rf {} +
  if [[ -d "$RANK_DIR" ]]; then
    find "$RANK_DIR" -mindepth 1 -maxdepth 1 ! -name 'Ranks' ! -name 'config.yml' ! -name 'Players' ! -name 'player-ranks.yml' -print -exec rm -rf {} +
  fi
fi

mkdir -p "$RANK_DIR"
if [[ -d "$TMP_DIR/Rank/Ranks" ]]; then
  rm -rf "$RANK_DIR/Ranks"
  cp -a "$TMP_DIR/Rank/Ranks" "$RANK_DIR/"
fi
if [[ -f "$TMP_DIR/Rank/config.yml" ]]; then
  cp -a "$TMP_DIR/Rank/config.yml" "$RANK_DIR/config.yml"
fi
if [[ -d "$TMP_DIR/Rank/Players" ]]; then
  rm -rf "$RANK_DIR/Players"
  cp -a "$TMP_DIR/Rank/Players" "$RANK_DIR/"
fi
if [[ -f "$TMP_DIR/Rank/player-ranks.yml" ]]; then
  cp -a "$TMP_DIR/Rank/player-ranks.yml" "$RANK_DIR/player-ranks.yml"
fi

echo "Reset complete for $SERVER_DIR"
