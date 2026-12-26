#!/bin/sh
# Jalankan satu file. Hasil kompilasi ditaruh di /tmp, karena penyimpanan HP (/mnt)
# tidak mengizinkan program dijalankan.
if [ $# -lt 1 ] || [ ! -f "$1" ]; then
    echo "Pakai: run <file.c|file.cpp|file.py|file.js> [argumen]" >&2
    exit 2
fi
src=$1
shift
case $src in -*) src=./$src ;; esac

case $src in
    *.py) exec python3 "$src" "$@" ;;
    *.js) exec node "$src" "$@" ;;
    *.c) compiler=gcc ;;
    *.cpp|*.cc|*.cxx) compiler=g++ ;;
    *) echo "Jenis file belum didukung: $src" >&2; exit 2 ;;
esac

out=$(mktemp -d /tmp/run.XXXXXX) || exit 1
trap 'rm -rf "$out"' EXIT
"$compiler" "$src" -o "$out/app" -lm || exit
"$out/app" "$@"
