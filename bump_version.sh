#!/usr/bin/env bash
set -e

NEW_NAME="$1"
if [ -z "$NEW_NAME" ]; then
  echo "Usage: ./bump_version.sh <new_version_name>"
  echo "Example: ./bump_version.sh 2.1-MStar"
  exit 1
fi

PROP_FILE="version.properties"
CURRENT_CODE=$(grep '^VERSION_CODE=' "$PROP_FILE" | cut -d'=' -f2)
NEXT_CODE=$((CURRENT_CODE + 1))

sed -i "s/^VERSION_CODE=.*/VERSION_CODE=${NEXT_CODE}/" "$PROP_FILE"
sed -i "s/^VERSION_NAME=.*/VERSION_NAME=${NEW_NAME}/" "$PROP_FILE"

echo "Updated -> versionCode: ${NEXT_CODE}, versionName: ${NEW_NAME}"
echo "Now run: git add . && git commit -m 'Release v${NEW_NAME}' && git push origin main"
