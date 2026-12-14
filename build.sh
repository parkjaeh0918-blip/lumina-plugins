#!/usr/bin/env bash
# Builds one jar per plugin into out/ using only the JDK (javac + jar).
#
# Usage:  ./build.sh [libs-folder] [PluginName]
#   libs-folder  Paper API jars (copy a Paper server's "libraries" folder here after its first start) and, for some
#                plugins, the jars of the plugins they use (floodgate). Default: libs
#   PluginName   build just one plugin, e.g. ./build.sh libs LuminaWeather
# Needs JDK 25 or newer on PATH (javac, jar); the Paper 26.1 API jars are Java 25 class files. Output runs on Java 21+.
set -u
root="$(cd "$(dirname "$0")" && pwd)"
libs="${1:-libs}"; only="${2:-}"
case "$libs" in /*) ;; *) libs="$root/$libs" ;; esac
[ -d "$libs" ] || { echo "libs folder not found: $libs (see README)"; exit 1; }
# Git Bash on Windows: javac is a Windows program, so it needs Windows paths and ';' between jars.
win=0; command -v cygpath >/dev/null 2>&1 && win=1
wpath() { if [ $win = 1 ]; then cygpath -w "$1"; else printf '%s\n' "$1"; fi; }
sep=':'; [ $win = 1 ] && sep=';'
cp="$(find "$libs" -name '*.jar' | while read -r j; do wpath "$j"; done | tr '\n' "$sep")"
out="$root/out"; tmp="$out/.classes"; mkdir -p "$tmp"
ok=0; bad=()
for dir in "$root"/plugins/*/; do
  name="$(basename "$dir")"
  [ -n "$only" ] && [ "$name" != "$only" ] && continue
  srcs=("$dir/src")
  if [ -f "$dir/requires.txt" ]; then
    while read -r r; do [ -n "$r" ] && srcs+=("$root/plugins/$r/src"); done < "$dir/requires.txt"
  fi
  cls="$tmp/$name"; rm -rf "$cls"; mkdir -p "$cls"
  find "${srcs[@]}" -name '*.java' | while read -r f; do wpath "$f"; done | sed 's/\\/\\\\/g' > "$tmp/$name.files"
  if ! javac -encoding UTF-8 --release 21 -nowarn -proc:none -cp "$cp" -d "$(wpath "$cls")" @"$(wpath "$tmp/$name.files")" > "$tmp/$name.log" 2>&1; then
    bad+=("$name"); echo "FAIL  $name  (see out/.classes/$name.log)"; continue
  fi
  cp -R "$dir"/resources/. "$cls"/
  ver="$(sed -n "s/^version:[ \"']*\([^\"' ]*\).*/\1/p" "$dir/resources/plugin.yml" | head -1)"; ver="${ver:-dev}"
  if jar --create --file "$out/$name-$ver.jar" -C "$cls" .; then
    ok=$((ok+1)); echo "OK    $name -> out/$name-$ver.jar"
  else
    bad+=("$name"); echo "FAIL  $name  (jar)"
  fi
done
echo
echo "built: $ok  failed: ${#bad[@]}"
[ ${#bad[@]} -eq 0 ] || { echo "failed: ${bad[*]}"; exit 1; }
