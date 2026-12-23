#!/usr/bin/env bash
# Termux-compatible live smoke test for Asser TV Cloud Worker & direct stream playback.
# Uses only core tools (bash, curl, awk, sed, grep) — no jq or python3 required.

set -u

BASE_URL="${CLOUD_WORKER_BASE:-https://assertv.savant47.workers.dev}"
SEARCH_QUERY="Only+Murders"
PASS_COUNT=0
FAIL_COUNT=0
WARN_COUNT=0

print_row() {
  local status="$1"
  local name="$2"
  local http_code="$3"
  local latency_ms="$4"
  local note="$5"
  printf "[%-4s] %-28s HTTP=%-3s %6sms  %s\n" "$status" "$name" "$http_code" "$latency_ms" "$note"
  case "$status" in
    PASS) PASS_COUNT=$((PASS_COUNT + 1)) ;;
    FAIL) FAIL_COUNT=$((FAIL_COUNT + 1)) ;;
    WARN) WARN_COUNT=$((WARN_COUNT + 1)) ;;
  esac
}

url_encode_basic() {
  printf '%s' "$1" | sed \
    -e 's/%/%25/g' \
    -e 's/:/%3A/g' \
    -e 's/\//%2F/g' \
    -e 's/?/%3F/g' \
    -e 's/=/%3D/g' \
    -e 's/&/%26/g' \
    -e 's/ /%20/g'
}

TMP_DIR="$(mktemp -d 2>/dev/null || mktemp -d -t assertv_smoke)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "======================================================================"
echo "Asser TV Live Cloud Worker Smoke Test"
echo "Target: $BASE_URL"
echo "======================================================================"

run_get() {
  local name="$1"
  local url="$2"
  local timeout_s="$3"
  local out_file="$4"
  local meta
  meta="$(curl -sS -L -m "$timeout_s" -o "$out_file" -w "%{http_code}|%{time_total}" "$url" 2>"$TMP_DIR/err.txt" || echo "000|0")"
  LAST_CODE="${meta%%|*}"
  local t_sec="${meta##*|}"
  LAST_MS="$(awk -v s="$t_sec" 'BEGIN { printf "%d", s * 1000 }')"
}

# 1. /config
run_get "GET /config" "$BASE_URL/config" 8 "$TMP_DIR/config.json"
if [ "$LAST_CODE" = "200" ] && grep -qE '"portals"|"version"|"ok"' "$TMP_DIR/config.json"; then
  print_row "PASS" "GET /config" "$LAST_CODE" "$LAST_MS" "config JSON received"
else
  print_row "FAIL" "GET /config" "$LAST_CODE" "$LAST_MS" "unexpected response"
fi

# 2. /api/probe
run_get "GET /api/probe" "$BASE_URL/api/probe" 8 "$TMP_DIR/probe.json"
if [ "$LAST_CODE" = "200" ] && [ -s "$TMP_DIR/probe.json" ]; then
  print_row "PASS" "GET /api/probe" "$LAST_CODE" "$LAST_MS" "probe responded"
else
  print_row "FAIL" "GET /api/probe" "$LAST_CODE" "$LAST_MS" "probe failed or empty"
fi

# 3. /api/search?q=Only+Murders
run_get "GET /api/search" "$BASE_URL/api/search?q=$SEARCH_QUERY&portals=topcinema,akwam,arabseed" 10 "$TMP_DIR/search.json"
FIRST_URL=""
FIRST_PORTAL=""
if [ "$LAST_CODE" = "200" ] && [ -s "$TMP_DIR/search.json" ]; then
  FIRST_URL="$(grep -oE '"url"[[:space:]]*:[[:space:]]*"https?://[^"]+"' "$TMP_DIR/search.json" | head -n 1 | sed -E 's/.*"([^"]+)"$/\1/' || true)"
  FIRST_PORTAL="$(grep -oE '"portal"[[:space:]]*:[[:space:]]*"[^"]+"' "$TMP_DIR/search.json" | head -n 1 | sed -E 's/.*"([^"]+)"$/\1/' || true)"
  if [ -n "$FIRST_URL" ]; then
    print_row "PASS" "GET /api/search" "$LAST_CODE" "$LAST_MS" "portal=${FIRST_PORTAL:-auto} found URL"
  else
    print_row "WARN" "GET /api/search" "$LAST_CODE" "$LAST_MS" "200 OK but no item URL matched"
  fi
else
  print_row "FAIL" "GET /api/search" "$LAST_CODE" "$LAST_MS" "search failed"
fi

# 4. /api/details
DETAILS_TARGET_URL="${FIRST_URL:-https://ak.sv/}"
DETAILS_PORTAL="${FIRST_PORTAL:-akwam}"
ENCODED_DETAILS_URL="$(url_encode_basic "$DETAILS_TARGET_URL")"
run_get "GET /api/details" "$BASE_URL/api/details?portal=$DETAILS_PORTAL&url=$ENCODED_DETAILS_URL" 10 "$TMP_DIR/details.json"
EXTRACT_TARGET_URL="$DETAILS_TARGET_URL"
if [ "$LAST_CODE" = "200" ] && [ -s "$TMP_DIR/details.json" ]; then
  CAND_EMBED="$(grep -oE '"(embedUrl|directStreamUrl|url)"[[:space:]]*:[[:space:]]*"https?://[^"]+"' "$TMP_DIR/details.json" | head -n 1 | sed -E 's/.*"([^"]+)"$/\1/' || true)"
  if [ -n "$CAND_EMBED" ]; then
    EXTRACT_TARGET_URL="$CAND_EMBED"
  fi
  print_row "PASS" "GET /api/details" "$LAST_CODE" "$LAST_MS" "portal=$DETAILS_PORTAL"
else
  print_row "FAIL" "GET /api/details" "$LAST_CODE" "$LAST_MS" "details failed"
fi

# 5. /api/extract?device=low_ram
ENCODED_EXTRACT_URL="$(url_encode_basic "$EXTRACT_TARGET_URL")"
run_get "GET /api/extract" "$BASE_URL/api/extract?portal=$DETAILS_PORTAL&url=$ENCODED_EXTRACT_URL&device=low_ram" 12 "$TMP_DIR/extract.json"
STREAM_URL=""
if [ "$LAST_CODE" = "200" ] && [ -s "$TMP_DIR/extract.json" ]; then
  STREAM_URL="$(grep -oE '"url"[[:space:]]*:[[:space:]]*"https?://[^"]+"' "$TMP_DIR/extract.json" | head -n 1 | sed -E 's/.*"([^"]+)"$/\1/' || true)"
  if [ -n "$STREAM_URL" ]; then
    print_row "PASS" "GET /api/extract (low_ram)" "$LAST_CODE" "$LAST_MS" "stream URL returned"
  else
    print_row "WARN" "GET /api/extract (low_ram)" "$LAST_CODE" "$LAST_MS" "200 OK but no stream URL in payload"
  fi
else
  print_row "FAIL" "GET /api/extract (low_ram)" "$LAST_CODE" "$LAST_MS" "extract failed"
fi

# 6. Verify direct stream reachability using lightweight GET Range (NEVER HEAD)
if [ -n "$STREAM_URL" ]; then
  META="$(curl -sS -L -m 3 -r 0-1024 -o "$TMP_DIR/chunk.bin" -w "%{http_code}|%{time_total}" "$STREAM_URL" 2>"$TMP_DIR/chunk_err.txt" || echo "000|0")"
  CHUNK_CODE="${META%%|*}"
  CHUNK_MS="$(awk -v s="${META##*|}" 'BEGIN { printf "%d", s * 1000 }')"
  if [ "$CHUNK_CODE" = "200" ] || [ "$CHUNK_CODE" = "206" ]; then
    print_row "PASS" "GET Range 0-1024 stream" "$CHUNK_CODE" "$CHUNK_MS" "direct stream reachable"
  else
    print_row "WARN" "GET Range 0-1024 stream" "$CHUNK_CODE" "$CHUNK_MS" "may require Referer/WebView"
  fi
else
  print_row "WARN" "GET Range 0-1024 stream" "N/A" "0" "skipped (no direct URL returned)"
fi

echo "======================================================================"
echo "Summary: PASS=$PASS_COUNT  WARN=$WARN_COUNT  FAIL=$FAIL_COUNT"
echo "======================================================================"
[ "$FAIL_COUNT" -eq 0 ]
