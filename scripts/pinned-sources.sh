# Sourced by the build and release scripts; ROOT is the project root.
WEB_PIN=9f0c1362a2f642edeb95115488811a18470b8fb1
CORE_PIN=9d3dee7f58f5a8931039d220a27c4590769231c8
CORE_TREE=71b169f302090c61f5f7f48943c21f561a954c8f
WEB_TREE=f089feb6a9910e065d715159744574f8c9573aae

# Produce the pristine source tar stream. An fdroid srclib or release archive
# may lack .git; verify its complete tree (paths, executable bits and content).
source_tar() (
  set -euo pipefail
  local name=$1 pin=$2 tree=$3 input=${4:-} tmp
  if [[ -z $input ]]; then
    input="$ROOT/build/pinned/$name"
    if [[ ! -d $input/.git ]]; then git init -q "$input"; fi
    if ! git -C "$input" cat-file -e "$pin^{commit}" 2>/dev/null; then
      git -C "$input" fetch --depth 1 "https://github.com/Stremio/$name.git" "$pin"
    fi
  fi
  if [[ -e $input/.git ]]; then
    [[ $(git -C "$input" rev-parse "$pin^{tree}") == "$tree" ]] || exit 1
    git -C "$input" archive "$pin"
  else
    input=$(realpath "$input")
    tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
    git -C "$tmp" init -q
    export GIT_DIR="$tmp/.git" GIT_WORK_TREE="$input"
    (cd "$input" && git -c core.autocrlf=false -c core.filemode=true add -f -A -- .)
    [[ $(git write-tree) == "$tree" ]] || { echo "Unexpected $name source tree (expected $pin)" >&2; exit 1; }
    git archive "$tree"
  fi
)
