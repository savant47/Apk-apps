#!/usr/bin/env bash
set -euo pipefail

# Automated GitHub Actions watcher for Asser TV (no external JSON deps required).
# Reads HEAD SHA and owner/repo from git, fetches GitHub token dynamically via
# `git credential fill`, and NEVER prints or persists credentials.

POLL_INTERVAL="${CI_POLL_INTERVAL:-10}"
TIMEOUT_SECONDS="${CI_TIMEOUT_SECONDS:-300}"

TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/ci_watch.XXXXXX")"
cleanup() {
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT

fail() {
  echo "CI_WATCH_ERROR: $*" >&2
  exit 1
}

command -v git >/dev/null 2>&1 || fail "git is required"
command -v curl >/dev/null 2>&1 || fail "curl is required"
command -v awk >/dev/null 2>&1 || fail "awk is required"

HEAD_SHA="$(git rev-parse HEAD 2>/dev/null)" || fail "Not inside a git repository or HEAD is invalid"
SHORT_SHA="${HEAD_SHA:0:7}"

parse_owner_repo() {
  local raw="$1"
  # Strip protocol and any embedded credentials (never echoed).
  local stripped="${raw#*://}"
  stripped="${stripped#*@}"
  # Handle SCP-style SSH URLs (git@github.com:owner/repo.git).
  if [[ "$stripped" == *:* && "$stripped" != */*:* ]]; then
    stripped="${stripped#*:}"
  else
    stripped="${stripped#*/}"
  fi
  stripped="${stripped%/}"
  stripped="${stripped%.git}"
  printf '%s' "$stripped"
}

REMOTE_URL="$(git remote get-url origin 2>/dev/null)" || fail "Could not read git remote 'origin'"
OWNER_REPO="$(parse_owner_repo "$REMOTE_URL")"
unset REMOTE_URL

if [[ ! "$OWNER_REPO" =~ ^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$ ]]; then
  fail "Could not parse owner/repo from origin remote"
fi

# Dynamically fetch GitHub token via git credential fill (never printed or logged).
GH_TOKEN="$(
  printf 'protocol=https\nhost=github.com\n\n' \
    | git credential fill 2>/dev/null \
    | awk -F= '$1=="password"{sub(/^password=/,""); print; exit}'
)"
[ -n "$GH_TOKEN" ] || fail "git credential fill did not return a GitHub token"

# Perform an authenticated GitHub REST API GET without placing the token in argv.
gh_api_get() {
  local url="$1"
  local out_file="$2"
  local http_code
  http_code="$(
    printf 'header = "Authorization: Bearer %s"\nheader = "Accept: application/vnd.github+json"\nheader = "X-GitHub-Api-Version: 2022-11-28"\nheader = "User-Agent: asser-tv-ci-watch"\n' "$GH_TOKEN" \
      | curl -sS -o "$out_file" -w '%{http_code}' -K - "$url"
  )" || return 1
  printf '%s' "$http_code"
}

# Fetch job logs while stripping Authorization on cross-origin redirect to blob storage.
gh_fetch_job_log() {
  local url="$1"
  local out_file="$2"
  local headers_file="$TMP_DIR/log_headers.txt"
  local http_code location

  : > "$headers_file"
  http_code="$(
    printf 'header = "Authorization: Bearer %s"\nheader = "Accept: application/vnd.github+json"\nheader = "X-GitHub-Api-Version: 2022-11-28"\nheader = "User-Agent: asser-tv-ci-watch"\n' "$GH_TOKEN" \
      | curl -sS -D "$headers_file" -o "$out_file" -w '%{http_code}' -K - "$url"
  )" || return 1

  if [[ "$http_code" == "301" || "$http_code" == "302" || "$http_code" == "303" || "$http_code" == "307" || "$http_code" == "308" ]]; then
    location="$(awk 'tolower($1)=="location:"{sub(/\r$/,""); $1=""; sub(/^ /,""); loc=$0} END{print loc}' "$headers_file")"
    [ -n "$location" ] || return 1
    http_code="$(curl -sS -L -o "$out_file" -w '%{http_code}' "$location")" || return 1
  fi

  [[ "$http_code" =~ ^2[0-9][0-9]$ ]]
}

# Minimal POSIX awk JSON object extractor (handles pretty-printed & compact JSON,
# escaped quotes, nested objects/arrays, and avoids external deps like jq/python3).
# Outputs tab-separated fields with "-" for empty/null values.
json_extract_objects() {
  local target_array="$1"
  local fields="$2"
  local json_file="$3"

  awk -v target_array="$target_array" -v fields_csv="$fields" '
    BEGIN {
      nfields = split(fields_csv, flist, ",")
      for (f = 1; f <= nfields; f++) wanted[flist[f]] = 1

      depth = 0
      arr_depth = 0
      in_str = 0
      esc = 0
      str_buf = ""
      tok = ""
      in_prim = 0

      in_target_arr = (target_array == "" ? 1 : 0)
      target_arr_depth = (target_array == "" ? 1 : 0)
      in_item = 0
      item_depth = 0
      item_expect = ""
      cur_key = ""
      top_key = ""
      top_expect = "key"
    }

    function clear_vals(    f) {
      for (f = 1; f <= nfields; f++) vals[flist[f]] = ""
    }

    function emit_item(    f, v, line) {
      line = ""
      for (f = 1; f <= nfields; f++) {
        v = vals[flist[f]]
        gsub(/[\t\r\n]/, " ", v)
        if (v == "") v = "-"
        line = (f == 1 ? v : line "\t" v)
      }
      print line
    }

    function finish_prim(    v) {
      if (!in_prim) return
      v = tok
      tok = ""
      in_prim = 0
      if (in_item && depth == item_depth && arr_depth == target_arr_depth && item_expect == "val") {
        if (v == "null") v = ""
        if (cur_key in wanted) vals[cur_key] = v
        item_expect = "comma"
      } else if (!in_target_arr && target_array != "" && depth == 1 && arr_depth == 0) {
        top_expect = "comma"
      }
    }

    function handle_string(s) {
      gsub(/\\\//, "/", s)
      if (in_item && depth == item_depth && arr_depth == target_arr_depth) {
        if (item_expect == "key") {
          cur_key = s
          item_expect = "colon"
        } else if (item_expect == "val") {
          if (cur_key in wanted) vals[cur_key] = s
          item_expect = "comma"
        }
      } else if (!in_target_arr && target_array != "" && depth == 1 && arr_depth == 0) {
        if (top_expect == "key") {
          top_key = s
          top_expect = "colon"
        } else {
          top_expect = "comma"
        }
      }
    }

    {
      len = length($0)
      for (i = 1; i <= len; i++) {
        c = substr($0, i, 1)

        if (in_str) {
          if (esc) {
            if (c == "n") str_buf = str_buf " "
            else if (c == "r" || c == "t") str_buf = str_buf " "
            else str_buf = str_buf c
            esc = 0
          } else if (c == "\\") {
            esc = 1
          } else if (c == "\"") {
            in_str = 0
            handle_string(str_buf)
            str_buf = ""
          } else {
            str_buf = str_buf c
          }
          continue
        }

        if (c == " " || c == "\t" || c == "\r" || c == "\n") {
          finish_prim()
          continue
        }

        if (c == "\"") {
          finish_prim()
          in_str = 1
          esc = 0
          str_buf = ""
          continue
        }

        if (c == "{") {
          finish_prim()
          depth++
          if (in_target_arr && !in_item && arr_depth == target_arr_depth) {
            if ((target_array == "" && depth == 1) || (target_array != "" && depth == 2)) {
              in_item = 1
              item_depth = depth
              item_expect = "key"
              cur_key = ""
              clear_vals()
            }
          } else if (!in_target_arr && target_array != "" && depth == 1 && arr_depth == 0) {
            top_expect = "key"
            top_key = ""
          }
          continue
        }

        if (c == "}") {
          finish_prim()
          if (in_item && depth == item_depth && arr_depth == target_arr_depth) {
            emit_item()
            in_item = 0
            item_depth = 0
          } else if (in_item && depth == item_depth + 1 && arr_depth == target_arr_depth && item_expect == "val") {
            item_expect = "comma"
          } else if (!in_target_arr && target_array != "" && depth == 2 && arr_depth == 0 && top_expect == "val") {
            top_expect = "comma"
          }
          depth--
          continue
        }

        if (c == "[") {
          finish_prim()
          arr_depth++
          if (!in_target_arr && target_array != "" && depth == 1 && arr_depth == 1 && top_key == target_array && top_expect == "val") {
            in_target_arr = 1
            target_arr_depth = 1
          }
          continue
        }

        if (c == "]") {
          finish_prim()
          if (in_target_arr && target_array != "" && arr_depth == target_arr_depth && depth == 1) {
            in_target_arr = 0
            top_expect = "comma"
          } else if (in_item && depth == item_depth && arr_depth == target_arr_depth + 1 && item_expect == "val") {
            item_expect = "comma"
          } else if (!in_target_arr && target_array != "" && depth == 1 && arr_depth == 1 && top_expect == "val") {
            top_expect = "comma"
          }
          arr_depth--
          continue
        }

        if (c == ":") {
          finish_prim()
          if (in_item && depth == item_depth && arr_depth == target_arr_depth && item_expect == "colon") {
            item_expect = "val"
          } else if (!in_target_arr && target_array != "" && depth == 1 && arr_depth == 0 && top_expect == "colon") {
            top_expect = "val"
          }
          continue
        }

        if (c == ",") {
          finish_prim()
          if (in_item && depth == item_depth && arr_depth == target_arr_depth) {
            item_expect = "key"
          } else if (!in_target_arr && target_array != "" && depth == 1 && arr_depth == 0) {
            top_expect = "key"
            top_key = ""
          }
          continue
        }

        in_prim = 1
        tok = tok c
      }
      finish_prim()
    }
  ' "$json_file"
}

extract_log_errors() {
  local raw_log="$1"
  local cleaned="$TMP_DIR/cleaned_job.log"
  local extracted="$TMP_DIR/extracted_errors.log"

  # Strip UTF-8 BOM, CR, ISO timestamp prefix, and ANSI escape sequences.
  sed -E '
    s/^\xef\xbb\xbf//
    s/\r$//
    s/^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]+)?Z ?//
  ' "$raw_log" | sed -E 's/\x1b\[[0-9;]*[A-Za-z]//g' > "$cleaned"

  awk '
    BEGIN { in_what = 0; in_exc = 0 }
    /^FAILURE:/ {
      print
      in_what = 0
      in_exc = 0
      next
    }
    /^\* What went wrong:/ {
      print
      in_what = 1
      in_exc = 0
      next
    }
    /^\* Exception is:/ {
      print
      in_what = 0
      in_exc = 1
      next
    }
    in_what {
      if ($0 == "" || $0 ~ /^\* (Try|Exception is|Get more help):/ || $0 ~ /^BUILD FAILED/ || $0 ~ /^=+$/ || $0 ~ /^##\[/) {
        in_what = 0
      } else {
        print
        next
      }
    }
    in_exc {
      if ($0 == "" || $0 ~ /^\* (Try|Get more help):/ || $0 ~ /^BUILD FAILED/ || $0 ~ /^=+$/ || $0 ~ /^##\[/) {
        in_exc = 0
      } else if ($0 !~ /^[[:space:]]+at /) {
        print
        next
      } else {
        in_exc = 0
      }
    }
    /^e: file:\/\/\// || /e: file:\/\/\// || /^e: / || /^> Task .* FAILED$/ || /^##\[error\]/ || /^BUILD FAILED/ {
      print
    }
  ' "$cleaned" > "$extracted"

  if [ -s "$extracted" ]; then
    cat "$extracted"
  else
    echo "(No Kotlin/Gradle error patterns matched; showing last 80 lines of failed job log)"
    tail -n 80 "$cleaned"
  fi
}

print_release_info() {
  local releases_file="$TMP_DIR/releases.json"
  local latest_file="$TMP_DIR/latest_release.json"
  local code matched_tag matched_url latest_tag latest_url

  matched_tag=""
  matched_url=""
  code="$(gh_api_get "https://api.github.com/repos/${OWNER_REPO}/releases?per_page=10" "$releases_file" || echo "000")"
  if [[ "$code" == "200" ]]; then
    while IFS=$'\t' read -r tag target r_url draft; do
      [ "$draft" = "true" ] && continue
      if [ "$target" = "$HEAD_SHA" ] && [ "$tag" != "-" ]; then
        matched_tag="$tag"
        matched_url="$r_url"
        break
      fi
    done < <(json_extract_objects "" "tag_name,target_commitish,html_url,draft" "$releases_file")
  fi

  if [ -n "$matched_tag" ]; then
    echo "RELEASE_TAG=${matched_tag}"
    [ -n "$matched_url" ] && [ "$matched_url" != "-" ] && echo "RELEASE_URL=${matched_url}"
    return
  fi

  # Fallback: check latest release and clearly mark it if target SHA differs.
  code="$(gh_api_get "https://api.github.com/repos/${OWNER_REPO}/releases/latest" "$latest_file" || echo "000")"
  if [[ "$code" == "200" ]]; then
    latest_tag="$(awk -F'"' '/"tag_name"[[:space:]]*:/{print $4; exit}' "$latest_file")"
    latest_url="$(awk -F'"' '/"html_url"[[:space:]]*:/{print $4; exit}' "$latest_file")"
    if [ -n "$latest_tag" ]; then
      echo "RELEASE_TAG=none (latest: ${latest_tag})"
      [ -n "$latest_url" ] && echo "LATEST_RELEASE_URL=${latest_url}"
      return
    fi
  fi
  echo "RELEASE_TAG=none"
}

echo "Watching GitHub Actions for ${OWNER_REPO} @ ${SHORT_SHA} (timeout: ${TIMEOUT_SECONDS}s, poll: ${POLL_INTERVAL}s)..."

RUNS_FILE="$TMP_DIR/runs.json"
JOBS_FILE="$TMP_DIR/jobs.json"
LOG_FILE="$TMP_DIR/job.log"

START_TIME="$(date +%s)"
LAST_STATE=""
RUN_ID=""
RUN_STATUS=""
RUN_CONCLUSION=""
RUN_URL=""

while true; do
  NOW="$(date +%s)"
  ELAPSED=$((NOW - START_TIME))

  HTTP_CODE="$(gh_api_get "https://api.github.com/repos/${OWNER_REPO}/actions/runs?head_sha=${HEAD_SHA}&per_page=20" "$RUNS_FILE" || echo "000")"
  if [[ "$HTTP_CODE" != "200" ]]; then
    echo "Warning: GitHub API returned HTTP ${HTTP_CODE} (${ELAPSED}s elapsed); retrying..." >&2
    if [ "$ELAPSED" -ge "$TIMEOUT_SECONDS" ]; then
      fail "Timed out after ${ELAPSED}s waiting for GitHub Actions API (last HTTP ${HTTP_CODE})"
    fi
    sleep "$POLL_INTERVAL"
    continue
  fi

  # Pick the latest workflow run (highest numeric ID) for HEAD_SHA.
  BEST_ID=0
  BEST_STATUS=""
  BEST_CONCLUSION=""
  BEST_URL=""
  BEST_NAME=""
  while IFS=$'\t' read -r rid rstatus rconclusion rurl rname; do
    if [[ "$rid" =~ ^[0-9]+$ ]] && [ "$rid" -gt "$BEST_ID" ]; then
      BEST_ID="$rid"
      BEST_STATUS="$rstatus"
      BEST_CONCLUSION="$rconclusion"
      BEST_URL="$rurl"
      BEST_NAME="$rname"
    fi
  done < <(json_extract_objects "workflow_runs" "id,status,conclusion,html_url,name" "$RUNS_FILE")

  if [ "$BEST_ID" -eq 0 ]; then
    CUR_STATE="waiting"
    if [ "$CUR_STATE" != "$LAST_STATE" ]; then
      echo "Waiting for workflow run to appear for ${SHORT_SHA}..."
      LAST_STATE="$CUR_STATE"
    fi
  else
    RUN_ID="$BEST_ID"
    RUN_STATUS="$BEST_STATUS"
    RUN_CONCLUSION="$BEST_CONCLUSION"
    RUN_URL="$BEST_URL"
    CUR_STATE="${RUN_ID}:${RUN_STATUS}:${RUN_CONCLUSION}"
    if [ "$CUR_STATE" != "$LAST_STATE" ]; then
      echo "Run #${RUN_ID} (${BEST_NAME}) status=${RUN_STATUS} conclusion=${RUN_CONCLUSION} (${ELAPSED}s)"
      LAST_STATE="$CUR_STATE"
    fi

    if [ "$RUN_STATUS" = "completed" ]; then
      if [ "$RUN_CONCLUSION" = "success" ]; then
        echo ""
        echo "CI_SUCCESS"
        echo "REPO=${OWNER_REPO}"
        echo "COMMIT=${HEAD_SHA}"
        echo "RUN_ID=${RUN_ID}"
        echo "RUN_URL=${RUN_URL}"
        print_release_info
        exit 0
      fi

      echo ""
      echo "CI_FAILURE"
      echo "REPO=${OWNER_REPO}"
      echo "COMMIT=${HEAD_SHA}"
      echo "RUN_ID=${RUN_ID}"
      echo "CONCLUSION=${RUN_CONCLUSION}"
      echo "RUN_URL=${RUN_URL}"

      JOBS_HTTP="$(gh_api_get "https://api.github.com/repos/${OWNER_REPO}/actions/runs/${RUN_ID}/jobs?per_page=100" "$JOBS_FILE" || echo "000")"
      if [[ "$JOBS_HTTP" != "200" ]]; then
        echo "Warning: Could not fetch jobs list (HTTP ${JOBS_HTTP})" >&2
        exit 1
      fi

      FOUND_FAILED=0
      while IFS=$'\t' read -r jid jstatus jconclusion jname; do
        [ -z "$jid" ] || [ "$jid" = "-" ] && continue
        if [ "$jconclusion" != "success" ] && [ "$jconclusion" != "skipped" ] && [ "$jconclusion" != "neutral" ]; then
          FOUND_FAILED=1
          echo ""
          echo "--- Failed job: ${jname} (id=${jid}, conclusion=${jconclusion}) ---"
          if gh_fetch_job_log "https://api.github.com/repos/${OWNER_REPO}/actions/jobs/${jid}/logs" "$LOG_FILE"; then
            extract_log_errors "$LOG_FILE"
          else
            echo "Warning: Failed to download logs for job ${jid}" >&2
          fi
        fi
      done < <(json_extract_objects "jobs" "id,status,conclusion,name" "$JOBS_FILE")

      if [ "$FOUND_FAILED" -eq 0 ]; then
        echo "(No individual failed jobs reported; inspect RUN_URL above)"
      fi
      exit 1
    fi
  fi

  if [ "$ELAPSED" -ge "$TIMEOUT_SECONDS" ]; then
    echo ""
    echo "CI_TIMEOUT"
    echo "REPO=${OWNER_REPO}"
    echo "COMMIT=${HEAD_SHA}"
    [ -n "$RUN_ID" ] && echo "RUN_ID=${RUN_ID}"
    [ -n "$RUN_URL" ] && echo "RUN_URL=${RUN_URL}"
    [ -n "$RUN_STATUS" ] && echo "LAST_STATUS=${RUN_STATUS}"
    exit 1
  fi

  sleep "$POLL_INTERVAL"
done
