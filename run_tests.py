#!/usr/bin/env python3
"""Run all packaging, native-transfer and batch-transfer regression tests."""
from pathlib import Path
import shutil
import tempfile
import zipfile
import sys
from build import ROOT, SRC, PKG, java_exe, run

sys.path.insert(0, str(ROOT/"tools"))
from make_project import pack

NAMES = ("1-cyan", "2-lime", "3-violet", "4-pink")
assets = SRC/"assets"
tests = ROOT/"tests"

def contents(path):
    with zipfile.ZipFile(path) as z:
        return {n:z.read(n) for n in z.namelist()}

with tempfile.TemporaryDirectory(prefix="watchpush-tests-") as tmp:
    w = Path(tmp)
    classes = w/"classes"
    projects = w/"projects"
    classes.mkdir()
    projects.mkdir()
    for n in NAMES:
        p = projects/(n+".wfp2.zip")
        pack(assets/(n+".rpk"), p, assets/(n+".png"))
        if contents(p) != contents(ROOT/"examples"/p.name):
            raise SystemExit(f"Bundled WFP2 payload does not match generated project: {n}")
    java = java_exe()
    files = ["DesignPackager.java", "NativeRpkInstallSession.java", "RpkInstallSession.java",
             "RpkInspector.java", "WatchPushProtocolCore.java", "LocalLanEndpoint.java", "NetworkStateNotice.java"]
    run(java, "com.sun.tools.javac.Main", "-encoding", "UTF-8", "-d", classes,
        *(tests/x for x in ("PackTests.java", "NativeTests.java", "BatchTests.java")), *(PKG/x for x in files))
    run(java, "-cp", classes, "tw.watchpush.local.PackTests", assets, projects, tests/"fixtures/legacy-wfp1-rejected.zip")
    rpks = [projects/(n+".repacked.rpk") for n in NAMES]
    for n,p in zip(NAMES,rpks):
        if p.read_bytes() != (assets/(n+".rpk")).read_bytes():
            raise SystemExit("Repacked bytes differ: "+n)
    run(java, "-cp", classes, "tw.watchpush.local.NativeTests", *rpks)
    run(java, "-cp", classes, "tw.watchpush.local.BatchTests", *rpks)
print("All 40 JVM regression cases passed; 4 WFP2 examples reconstructed byte-for-byte.")
