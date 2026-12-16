#!/usr/bin/env python3
"""Same-format solid tar.xz marginal comparison; never publishes either pack."""
import hashlib
import io
import json
import os
import subprocess
import sys
import tarfile
import time
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = Path.cwd()
PINS = json.loads((HERE / "pins.json").read_text())
WORK = ROOT / "solid-pack-work"
CORPUS = WORK / "original"
NATIVE = "libskiko-linux-x64.so"
MANIFEST = "SHA256SUMS"
# Fixed file order, including one shared (byte-identical) Windows ICU datum.
FILES = (
    "icudtl.dat", "libskiko-linux-x64.so", "libskiko-macos-x64.dylib", "skiko-windows-x64.dll",
    "libskiko-linux-arm64.so", "libskiko-macos-arm64.dylib", "skiko-windows-arm64.dll",
)
CHUNK = 1 << 20
XZ = ["xz", "-T1", "--check=crc64", "--lzma2=preset=9,dict=128MiB"]
ENV = {k: v for k, v in os.environ.items() if k not in ("XZ_OPT", "XZ_DEFAULTS")}

def sha_file(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()

def require(condition, reason):
    if not condition:
        raise RuntimeError(reason)

def validate_original():
    for name in FILES:
        f = CORPUS / name
        pin = PINS["files"][name]
        require(f.stat().st_size == pin["bytes"] and sha_file(f) == pin["sha256"], "unexpected corpus: " + name)

def prepare():
    require(set(PINS["files"]) == set(FILES) and len(PINS["jars"]) == 6, "manifest shape")
    CORPUS.mkdir(parents=True)
    copies = {}
    for host, pin in PINS["jars"].items():
        path = ROOT / ("official.jar" if host == "linux-x64" else "solid-" + host + ".jar")
        require(sha_file(path) == pin["sha256"], "official JAR SHA: " + host)
        with zipfile.ZipFile(path) as archive:
            name = pin["library"]
            binary = archive.read(name)
            pin_native = PINS["files"][name]
            require(len(binary) == pin_native["bytes"], "official native size: " + name)
            require(archive.read(name + ".sha256").decode("ascii").strip() == pin_native["sha256"], "embedded SHA: " + name)
            (CORPUS / name).write_bytes(binary)
            if host.startswith("windows-"):
                copies[host] = archive.read("icudtl.dat")
    require(len(copies) == 2 and copies["windows-arm64"] == copies["windows-x64"], "Windows ICU data not shared")
    (CORPUS / "icudtl.dat").write_bytes(copies["windows-x64"])
    validate_original()
    fixture = b"Solid-XZ option and decode preflight\n"
    packed = subprocess.run(XZ, input=fixture, capture_output=True, env=ENV, check=True, timeout=20)
    restored = subprocess.run(["xz", "-T1", "-dc"], input=packed.stdout, capture_output=True, env=ENV, check=True, timeout=20)
    require(restored.stdout == fixture, "XZ roundtrip")
    print("Pinned official six native libraries and shared ICU checked; %d original file bytes." %
          sum((CORPUS / n).stat().st_size for n in FILES), flush=True)

def tarinfo(name, size):
    i = tarfile.TarInfo(name)
    i.size, i.uid, i.gid, i.mtime, i.mode = size, 0, 0, 0, 0o644
    return i

def pack(source, archive, hashes):
    manifest = "".join(hashes[n]+"  "+n+"\n" for n in FILES).encode("ascii")
    start = time.perf_counter()
    with archive.open("xb") as out:
        with subprocess.Popen(XZ, stdin=subprocess.PIPE, stdout=out, env=ENV) as proc:
            assert proc.stdin is not None
            with proc.stdin as feed:
                with tarfile.open(fileobj=feed, mode="w|", bufsize=CHUNK, format=tarfile.USTAR_FORMAT) as tar:
                    for name in FILES:
                        path = source[name]
                        with path.open("rb") as raw:
                            tar.addfile(tarinfo(name, path.stat().st_size), raw)
                    tar.addfile(tarinfo(MANIFEST, len(manifest)), io.BytesIO(manifest))
            require(proc.wait() == 0, "xz encode failed")
        out.flush()
        os.fsync(out.fileno())
    return time.perf_counter()-start

def unpack(archive, output, sources, hashes):
    start = time.perf_counter()
    output.mkdir()
    listed = []
    with subprocess.Popen(["xz","-T1","--decompress","--stdout","--",str(archive)], stdout=subprocess.PIPE, env=ENV) as proc:
        assert proc.stdout is not None
        with tarfile.open(fileobj=proc.stdout, mode="r|", bufsize=CHUNK) as tar:
            for entry in tar:
                want = (FILES + (MANIFEST,))[len(listed)] if len(listed) <= len(FILES) else None
                require(entry.isreg() and entry.name == want, "unexpected archive record")
                if want in FILES:
                    require(entry.size == sources[want].stat().st_size, "restored size " + want)
                f = tar.extractfile(entry)
                require(f is not None, "missing tar payload")
                with f, (output / entry.name).open("xb") as out:
                    while True:
                        buf = f.read(CHUNK)
                        if not buf:
                            break
                        out.write(buf)
                listed.append(entry.name)
        while proc.stdout.read(CHUNK):
            pass
        require(proc.wait() == 0, "xz decode failed")
    require(tuple(listed) == FILES + (MANIFEST,), "missing archive records")
    expected_manifest = "".join(hashes[n]+"  "+n+"\n" for n in FILES)
    require((output / MANIFEST).read_text() == expected_manifest, "archive manifest mismatch")
    for name in FILES:
        require(sha_file(output / name) == hashes[name], "restored SHA " + name)
    return time.perf_counter()-start

def compare(candidate):
    validate_original()
    candidate = Path(candidate).resolve(strict=True)
    check = candidate.read_bytes()
    require(check[:6] == b"\x7fELF\x02\x01" and check[18:20] == b"\x3e\0", "candidate is not x64 ELF")
    candidate_sha = hashlib.sha256(check).hexdigest()
    require(candidate_sha != PINS["files"][NATIVE]["sha256"], "candidate is the published native")
    del check
    orig = {name:CORPUS / name for name in FILES}
    var = {**orig, NATIVE:candidate}
    digests = {name:PINS["files"][name]["sha256"] for name in FILES}
    sources = {"official":orig, "one-linux-replacement":var}
    hashes = {"official":digests, "one-linux-replacement":{**digests, NATIVE:candidate_sha}}
    summary = ["### Matched six-native + shared ICU solid tar.xz", 
               "Only Linux x64 changes; not the exact-original D1S record or a compatibility claim.",
               "All seven SHA-256 digests checked after each full extraction, from a standalone archive.",
               "Same runner, USTAR, XZ preset 9 / 128 MiB / single-thread. Shared-CI timing, not a hardware guarantee.",
               "Candidate native SHA-256: " + candidate_sha, "",
               "| inputs | packed bytes | encode s (including fsync) | full decode + writes + SHA s, three fresh directories |",
               "|---|---:|---:|---|"]
    sizes = {}
    for mode, paths in sources.items():
        archive = WORK / (mode + ".tar.xz")
        encode = pack(paths, archive, hashes[mode])
        sizes[mode] = archive.stat().st_size
        trials = [unpack(archive, WORK / (mode+"-restore-"+str(n)), paths, hashes[mode]) for n in range(3)]
        line = "| %s | %d | %.3f | %s |" % (mode,sizes[mode],encode,", ".join("%.3f" % t for t in trials))
        summary.append(line)
        print(line,flush=True)
        print("archive.sha256=" + sha_file(archive),flush=True)
    delta = sizes["official"] - sizes["one-linux-replacement"]
    summary.extend(["", "Replacement saves %+d bytes (%+.3f%%); only this archive format and these inputs." %
                        (delta, 100.0*delta/sizes["official"])])
    result = "\n".join(summary) + "\n"
    print(result,flush=True)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"],"a") as job:
            job.write(result)

if __name__ == "__main__":
    if sys.argv[1:] == ["prepare"]:
        prepare()
    elif len(sys.argv) == 3 and sys.argv[1] == "compare":
        compare(sys.argv[2])
    else:
        raise SystemExit("usage: pack.py prepare | compare path/to/candidate.so")
