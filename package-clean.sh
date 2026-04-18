#!/usr/bin/env bash
set -euo pipefail

ARCHIVE_NAME="YJCore-clean.zip"
PROJECT_ROOT="$(pwd)"

required_paths=(
  "src"
  "gradle"
  "build.gradle.kts"
  "settings.gradle.kts"
  "gradlew"
  "gradlew.bat"
)

optional_paths=(
  "gradle.properties"
  "scripts"
)

exclude_patterns=(
  "build/*"
  ".gradle/*"
  "*.log"
  ".bash_history"
  "*.tmp"
  "*.temp"
  "*~"
  "*.swp"
  "*.swo"
  ".DS_Store"
  "__pycache__/*"
  ".idea/*"
  ".vscode/*"
)

for path in "${required_paths[@]}"; do
  if [[ ! -e "$path" ]]; then
    printf 'Missing required path: %s\n' "$path" >&2
    exit 1
  fi
done

include_items=()

for path in "${required_paths[@]}" "${optional_paths[@]}"; do
  if [[ -e "$path" ]]; then
    include_items+=("$path")
  fi
done

while IFS= read -r -d '' md_file; do
  include_items+=("${md_file#./}")
done < <(find . -type f -name '*.md' -not -path './build/*' -not -path './.gradle/*' -print0)

declare -A seen=()
unique_items=()
for item in "${include_items[@]}"; do
  normalized="${item#./}"
  [[ -n "$normalized" ]] || continue
  if [[ -z "${seen[$normalized]+x}" ]]; then
    seen["$normalized"]=1
    unique_items+=("$normalized")
  fi
done

mapfile -t included_files < <(
  {
    for item in "${unique_items[@]}"; do
      if [[ -d "$item" ]]; then
        find "$item" \
          -path "$item/build" -prune -o \
          -path "$item/.gradle" -prune -o \
          -type f -print
      elif [[ -f "$item" ]]; then
        printf '%s\n' "$item"
      fi
    done
  } | sed 's#^\./##' | sort -u
)

filtered_files=()
excluded_files=()

matches_exclude() {
  local file="$1"
  for pattern in "${exclude_patterns[@]}"; do
    if [[ "$file" == $pattern ]]; then
      return 0
    fi
  done
  return 1
}

for file in "${included_files[@]}"; do
  if matches_exclude "$file"; then
    excluded_files+=("$file")
  else
    filtered_files+=("$file")
  fi
done

if [[ ${#filtered_files[@]} -eq 0 ]]; then
  printf 'No files selected for archive.\n' >&2
  exit 1
fi

printf 'Project root: %s\n' "$PROJECT_ROOT"
printf 'Archive: %s\n\n' "$ARCHIVE_NAME"

printf 'Included files (%d):\n' "${#filtered_files[@]}"
printf '  %s\n' "${filtered_files[@]}"
printf '\n'

printf 'Excluded patterns:\n'
printf '  %s\n' "${exclude_patterns[@]}"
printf '\n'

if [[ ${#excluded_files[@]} -gt 0 ]]; then
  printf 'Excluded files detected (%d):\n' "${#excluded_files[@]}"
  printf '  %s\n' "${excluded_files[@]}"
  printf '\n'
fi

rm -f "$ARCHIVE_NAME"
zip -q -9 "$ARCHIVE_NAME" "${filtered_files[@]}"

printf 'Created %s with %d files.\n' "$ARCHIVE_NAME" "${#filtered_files[@]}"
