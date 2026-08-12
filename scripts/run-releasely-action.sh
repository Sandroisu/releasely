#!/usr/bin/env bash

set -euo pipefail

: "${GITHUB_ACTION_PATH:?GITHUB_ACTION_PATH is required}"
: "${GITHUB_WORKSPACE:?GITHUB_WORKSPACE is required}"
: "${GITHUB_OUTPUT:?GITHUB_OUTPUT is required}"
: "${RELEASELY_PROJECT_PATH=.}"
: "${RELEASELY_BASE_REF=}"
: "${RELEASELY_FAIL_ON=HIGH}"
: "${RELEASELY_MARKDOWN_REPORT=build/releasely/report.md}"
: "${RELEASELY_JSON_REPORT=build/releasely/report.json}"

normalize_from_workspace() {
  local input_path=$1
  local candidate

  if [[ "$input_path" = /* ]]; then
    candidate=$input_path
  else
    candidate="$GITHUB_WORKSPACE/$input_path"
  fi

  realpath -m -- "$candidate"
}

require_workspace_report_path() {
  local report_path=$1
  local workspace_path=$2

  if [[ "$report_path" != "$workspace_path"/* ]]; then
    echo "Releasely report path must be inside GITHUB_WORKSPACE: $report_path" >&2
    return 1
  fi
}

write_output() {
  local output_name=$1
  local output_value=$2
  local delimiter="RELEASELY_OUTPUT_${RANDOM}_$$"

  {
    printf '%s<<%s\n' "$output_name" "$delimiter"
    printf '%s\n' "$output_value"
    printf '%s\n' "$delimiter"
  } >> "$GITHUB_OUTPUT"
}

workspace_path=$(realpath -m -- "$GITHUB_WORKSPACE")
project_path=$(normalize_from_workspace "$RELEASELY_PROJECT_PATH")
markdown_report_path=$(normalize_from_workspace "$RELEASELY_MARKDOWN_REPORT")
json_report_path=$(normalize_from_workspace "$RELEASELY_JSON_REPORT")

require_workspace_report_path "$markdown_report_path" "$workspace_path"
require_workspace_report_path "$json_report_path" "$workspace_path"

mkdir -p -- "$(dirname -- "$markdown_report_path")"
mkdir -p -- "$(dirname -- "$json_report_path")"

report_staging_directory=$(mktemp -d)
staged_markdown_report="$report_staging_directory/report.md"
staged_json_report="$report_staging_directory/report.json"
cleanup_report_staging() {
  rm -f -- "$staged_markdown_report" "$staged_json_report"
  rmdir -- "$report_staging_directory" 2>/dev/null || true
}
trap cleanup_report_staging EXIT

cli_path="$GITHUB_ACTION_PATH/build/install/releasely/bin/releasely"
if [[ ! -x "$cli_path" ]]; then
  echo "Releasely executable was not found after installDist: $cli_path" >&2
  exit 1
fi

cli_arguments=(
  scan
  --path "$project_path"
  --markdown-report "$staged_markdown_report"
  --json-report "$staged_json_report"
)

if [[ -n "$RELEASELY_BASE_REF" ]]; then
  cli_arguments+=(--base-ref "$RELEASELY_BASE_REF")
fi

if [[ -n "$RELEASELY_FAIL_ON" ]]; then
  cli_arguments+=(--fail-on "$RELEASELY_FAIL_ON")
fi

releasely_exit_code=0
"$cli_path" "${cli_arguments[@]}" || releasely_exit_code=$?

if [[ "$releasely_exit_code" -eq 0 || "$releasely_exit_code" -eq 1 ]]; then
  if [[ ! -d "$markdown_report_path" && ! -d "$json_report_path" ]] &&
    [[ -f "$staged_markdown_report" && -f "$staged_json_report" ]] &&
    mv -f -- "$staged_markdown_report" "$markdown_report_path" &&
    mv -f -- "$staged_json_report" "$json_report_path"; then
    write_output markdown-report-path "$markdown_report_path"
    write_output json-report-path "$json_report_path"
    printf 'reports-valid=true\n' >> "$GITHUB_OUTPUT"
  else
    echo "Releasely did not produce two publishable reports for this run." >&2
    releasely_exit_code=2
  fi
fi

exit "$releasely_exit_code"
