#!/usr/bin/env bash
set -euo pipefail
root="$(pwd -P)"
harness="$root/lab-source/stock-loader"
work="$root/stock-loader-evidence"
official="$root/compixel.jar"
original_hash=3520a426442379023fd94e6d9110dca65747adaa7fc8748425e95ac01ed40dcf
java="$JAVA_HOME/bin/java"
fonts="$root/pinned-fonts/usr/share/fonts/truetype/noto"
cpus="$(python3 -c 'import os; cpus=sorted(os.sched_getaffinity(0)); assert len(cpus)>=2; print(",".join(map(str,cpus[:2])))')"
clean=(env -u CLASSPATH -u JAVA_TOOL_OPTIONS -u JDK_JAVA_OPTIONS -u _JAVA_OPTIONS -u LD_PRELOAD -u LD_LIBRARY_PATH)
run_probe() {
  local trial="$1" flavor="$2" sha="$3" runtime="$4" path="$work/$1"
  mkdir "$path"
  mkdir "$path"/{home,skiko,tmp}
  (
    cd "$path"
    if ! timeout 90s "${clean[@]}" HOME="$path/home" LC_ALL=C.UTF-8 TZ=UTC taskset -c "$cpus" "$java" \
      -XX:ActiveProcessorCount=2 -Xmx1024m -Djava.awt.headless=true -Duser.language=en -Duser.country=US \
      "-Duser.home=$path/home" "-Djava.io.tmpdir=$path/tmp" "-Dskiko.data.path=$path/skiko" \
      -Xlog:library=info:file=native.log -cp "$work/classes:$runtime:$(cat "$work/deps.cp")" \
      Probe "$flavor" "$sha" "$original_hash" "$fonts" "$runtime" "$trial" >stdout.log 2>stderr.log; then
      cat stderr.log
      tail -n 12 native.log || true
      exit 1
    fi
    cat identity.txt deterministic.txt
  )
}
case "${1:?use prepare or compare}" in
  prepare)
    mkdir "$work"
    mkdir "$work"/{classes,deps}
    printf '%s  %s\n' 157453e9a7c4d1316ce8b7381cb35cf39724bbea9154d0cd56f8c8d902f3d18a "$official" | sha256sum -c -
    python3 - "$official" "$work/deps" <<'PY'
import sys
import zipfile
from pathlib import Path
with zipfile.ZipFile(sys.argv[1]) as jar:
    deps = [name for name in jar.namelist() if name.startswith('META-INF/jarjar/') and name.endswith('.jar')]
    assert deps and len(deps) == len({Path(name).name for name in deps})
    for name in deps:
        Path(sys.argv[2], Path(name).name).write_bytes(jar.read(name))
PY
    deps="$(find "$work/deps" -maxdepth 1 -type f -name '*.jar' | LC_ALL=C sort | paste -sd:)"
    printf '%s\n' "$root/kotlin.jar:$root/coroutines.jar:$root/xz-java.jar:$deps" > "$work/deps.cp"
    timeout 90s "${clean[@]}" "$java" -XX:ActiveProcessorCount=2 -jar "$root/ecj.jar" -17 -proc:none -g:none \
      -d "$work/classes" -classpath "$official:$(cat "$work/deps.cp")" "$root/SkikoNatives.java" "$harness/Probe.java"
    run_probe official-preflight official "$original_hash" "$official"
    ;;
  compare)
    candidate="$(realpath "${2:?pass the freshly linked candidate ELF}")"
    expected="$(sha256sum < "$candidate" | cut -d' ' -f1)"
    test "$expected" != "$original_hash"
    runtime="$work/runtime-test.jar"
    observed="$(python3 "$harness/repack.py" "$official" "$candidate" "$runtime")"
    test "$observed" = "$expected"
    run_probe candidate-1 candidate "$expected" "$runtime"
    run_probe official-1 official "$original_hash" "$official"
    run_probe candidate-2 candidate "$expected" "$runtime"
    run_probe official-2 official "$original_hash" "$official"
    for name in deterministic.txt frame.bgra frame.png; do
      for trial in candidate-1 candidate-2 official-2; do
        if ! cmp "$work/official-1/$name" "$work/$trial/$name"; then
          printf 'Stock-loader output differs for %s: %s\n' "$trial" "$name" >&2
          sha256sum "$work/official-1/$name" "$work/$trial/$name"
          if [ "$name" = deterministic.txt ]; then diff -u "$work/official-1/$name" "$work/$trial/$name" || true; fi
          exit 1
        fi
      done
    done
    {
      echo "### Stock Compixel loader and headless Compose parity passed on Linux x64"
      echo "Original loader; official and candidate twice each in fresh JVMs and caches."
      echo "Strict byte equality across pixels, PNG and layout metrics. Not GPU/game or speed acceptance."
      echo '~~~'
      cat "$work/candidate-1/identity.txt" "$work/official-1/identity.txt"
      cat "$work/official-1/deterministic.txt"
      echo '~~~'
    } | tee -a "$GITHUB_STEP_SUMMARY"
    ;;
  *) echo "Unknown mode" >&2; exit 2 ;;
esac
