import csv
import math
import os
import random
import re
import statistics
import subprocess
import sys
from pathlib import Path

ROOT = Path.cwd().resolve()
WORK = ROOT / "stock-loader-evidence"
HARNESS = ROOT / "lab-source" / "stock-loader"
OFFICIAL = ROOT / "compixel.jar"
ORIGINAL = "3520a426442379023fd94e6d9110dca65747adaa7fc8748425e95ac01ed40dcf"
FONTS = ROOT / "pinned-fonts/usr/share/fonts/truetype/noto"
JAVA = str(Path(os.environ["JAVA_HOME"]) / "bin/java")
DEPS = (WORK / "deps.cp").read_text().strip()
CPUS = ",".join(map(str, sorted(os.sched_getaffinity(0))[:2]))
ENV = {key: value for key, value in os.environ.items() if key not in (
    "CLASSPATH", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "LD_PRELOAD", "LD_LIBRARY_PATH")}
ENV.update({"LC_ALL": "C.UTF-8", "TZ": "UTC"})
METRICS = ("shape_layout", "canvas_paint", "compose_update_layout_draw")
EXPECTED = {"shape_layout": 600, "canvas_paint": 180, "compose_update_layout_draw": 600}
SWEEPS = ((.95, 5.), (.99, 10.))
SEED = 16122026

def quantile(values, p):
    return sorted(values)[max(0, math.ceil(len(values)*p)-1)]

def ratio_percent(log_delta):
    return math.expm1(log_delta)*100.

def proc(args, **kwargs):
    return subprocess.run(args, env=ENV, check=True, timeout=125, **kwargs)

def run(block, label, native, sha, jar):
    directory = WORK / ("perf-%02d-%s" % (block, label))
    directory.mkdir()
    for key in ("home", "tmp", "skiko"):
        (directory / key).mkdir()
    args = ["taskset", "-c", CPUS, "env", "HOME=" + str(directory / "home"), JAVA,
            "-XX:ActiveProcessorCount=2", "-Xms1024m", "-Xmx1024m",
            "-Xlog:gc=info:file=gc.log", "-Djava.awt.headless=true",
            "-Duser.language=en", "-Duser.country=US", "-Duser.home=" + str(directory / "home"),
            "-Djava.io.tmpdir=" + str(directory / "tmp"), "-Dskiko.data.path=" + str(directory / "skiko"),
            "-cp", "%s:%s:%s" % (WORK / "classes", jar, DEPS), "Perf", native, sha, ORIGINAL, str(FONTS), str(jar)]
    p = subprocess.run(
        args, cwd=directory, env=ENV, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, timeout=125)
    if p.returncode:
        print(p.stdout, flush=True)
        p.check_returncode()
    identity = (directory / "identity.txt").read_text()
    assert "sha256=" + sha + "\n" in identity and "existsAndMapped=true" in identity, identity
    csv_map = {m: [] for m in METRICS}
    with (directory / "samples.csv").open() as f:
        for row in csv.DictReader(f):
            csv_map[row["workload"]].append(int(row["ns"]))
    timer = max(1, int((directory / "timer-ns.txt").read_text().strip()))
    assert all(len(seq) == EXPECTED[m] and min(seq) >= 100*timer for m,seq in csv_map.items()), (timer, {m:min(seq) for m,seq in csv_map.items()})
    startups = {key: float(ms) for key, ms in re.findall(r"load\.(install|firstJni)\.ms=([0-9.]+)", p.stdout)}
    assert set(startups) == {"install","firstJni"}, p.stdout
    return {m: {p: quantile(seq,p) for p,_ in SWEEPS} for m,seq in csv_map.items()}, startups, (directory / "verified.txt").read_text()

def main():
    candidate = len(sys.argv) > 1
    blocks = 8
    states = {"A": ("official", ORIGINAL, OFFICIAL), "A2": ("official", ORIGINAL, OFFICIAL)}
    if candidate:
        candidate_so = Path(sys.argv[1]).resolve(strict=True)
        jar = WORK / "runtime-test.jar"
        if not jar.exists():
            observed = proc([sys.executable,str(HARNESS/"repack.py"),str(OFFICIAL),str(candidate_so),str(jar)],capture_output=True,text=True).stdout.strip()
        else:
            observed = proc(["sha256sum",str(candidate_so)],capture_output=True,text=True).stdout.split()[0]
        assert re.fullmatch("[a-f0-9]{64}", observed) and observed != ORIGINAL
        states["B"] = ("candidate", observed, jar)
    else:
        states["B"] = states["A"]
    proc([JAVA,"-XX:ActiveProcessorCount=2","-jar",str(ROOT/"ecj.jar"),"-17","-proc:none","-g:none","-d",str(WORK/"classes"),
          "-classpath","%s:%s:%s" % (WORK/"classes",OFFICIAL,DEPS),str(HARNESS/"Perf.java")])
    randomizer = random.Random(SEED)
    runs = []
    oracle = None
    for index in range(blocks):
        order = list(states)
        randomizer.shuffle(order)
        print("Process block %d order: %s" % (index+1, " ".join(order)),flush=True)
        result = {}
        for label in order:
            data,startup,correct = run(index+1,label,*states[label])
            if oracle is None:
                oracle = correct
            if correct != oracle:
                raise RuntimeError("layout/frame parity failed in block %d (%s)\n%s\nexpected\n%s" % (index+1,label,correct,oracle))
            result[label] = (data,startup)
        runs.append(result)
    print(oracle.rstrip())
    print("Fresh JVM/cache runs: %d x 3; runner CPUs %s; startup is not subject to warm gates." % (blocks,CPUS))
    for stage in ("install","firstJni"):
        a = [r[l][1][stage] for r in runs for l in ("A","A2")]
        b = [r["B"][1][stage] for r in runs]
        print("startup %s ms: official median %.3f p95 %.3f; %s median %.3f p95 %.3f" %
            (stage,statistics.median(a),quantile(a,.95),"candidate" if candidate else "official replay",statistics.median(b),quantile(b,.95)))
    statuses = []
    rng = random.Random(SEED + 1)
    for w in METRICS:
        for p,limit in SWEEPS:
            jitter, offsets, a_ms, b_ms = [], [], [], []
            for r in runs:
                a,a2,b = [r[l][0][w][p] for l in ("A","A2","B")]
                jitter.append(abs(math.log(a/a2)))
                offsets.append(math.log(b) - (math.log(a)+math.log(a2))/2)
                a_ms.append(math.sqrt(a*a2)/1e6)
                b_ms.append(b/1e6)
            boot = [statistics.median(rng.choices(offsets,k=blocks)) for _ in range(12000)]
            j = ratio_percent(quantile(jitter,.75))
            low,point,high = map(ratio_percent,(quantile(boot,.05),statistics.median(offsets),quantile(boot,.95)))
            status = ("NOISY" if j>limit else "PASS" if high<=limit else "FAIL" if low>limit else "INCONCLUSIVE")
            statuses.append(status)
            print("%s p%d (batch ms %.4f→%.4f): delta %+.2f%%; 90%% block-bootstrap [%+.2f%%, %+.2f%%]; A/A q75 %.2f%%; gate +%.0f%% %s" %
                  (w,round(p*100),statistics.median(a_ms),statistics.median(b_ms),point,low,high,j,limit,status))
    if candidate:
        print("WARM GATE:", "PASS" if all(s=="PASS" for s in statuses) else "NOT CLEARED (see per-metric gate)")
    else:
        print("BASELINE-ONLY PREFLIGHT: three official runs per block; no candidate performance claim.")

if __name__ == "__main__":
    main()
