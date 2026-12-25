#!/usr/bin/env python3
"""Build WatchPush 1.7 with an already installed SDK. No downloads or device writes."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent
SRC = ROOT / "app/src/main"
PKG = SRC / "java/tw/watchpush/local"

def java_exe():
    if os.environ.get("JAVA_HOME"):
        p = Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
        if p.is_file():
            return str(p)
    p = shutil.which("java")
    if p:
        return p
    raise SystemExit("JDK 17+ is required (JAVA_HOME or PATH).")

def sdk_path(value):
    options = [value, os.environ.get("ANDROID_SDK_ROOT"), os.environ.get("ANDROID_HOME")]
    if os.name == "nt" and os.environ.get("LOCALAPPDATA"):
        options.append(str(Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"))
    elif os.name == "posix":
        options.extend([str(Path.home() / "Android/Sdk"), str(Path.home() / "Library/Android/sdk")])
    for p in options:
        if p and (Path(p) / "platforms/android-35/android.jar").is_file():
            return Path(p).resolve()
    raise SystemExit("Android SDK Platform 35 is missing; set --sdk or ANDROID_SDK_ROOT.")

def run(*cmd):
    subprocess.run([str(x) for x in cmd], check=True)

def build(args):
    sdk = sdk_path(args.sdk)
    b = sdk / "build-tools" / args.build_tools
    android = sdk / "platforms/android-35/android.jar"
    java = java_exe()
    suffix = ".exe" if os.name == "nt" else ""
    aapt2, zipalign = b / ("aapt2" + suffix), b / ("zipalign" + suffix)
    d8, signer = b / "lib/d8.jar", b / "lib/apksigner.jar"
    for p in (aapt2, zipalign, d8, signer):
        if not p.is_file():
            raise SystemExit(f"Missing {p}; install SDK Build Tools {args.build_tools}.")
    if args.keystore:
        if not args.alias or not Path(args.keystore).is_file() or not os.environ.get("WATCHPUSH_KS_PASS"):
            raise SystemExit("Signing requires --keystore, --alias, an existing key, and WATCHPUSH_KS_PASS.")
    dest = Path(args.out).resolve()
    dest.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="watchpush-build-") as tmp:
        w = Path(tmp)
        for name in ("gen", "classes", "dex"):
            (w / name).mkdir()
        run(aapt2, "compile", "--dir", SRC/"res", "-o", w/"resources.zip")
        run(aapt2, "link", "-I", android, "--manifest", SRC/"AndroidManifest.xml",
            "-A", SRC/"assets", "--java", w/"gen", "-o", w/"resource.apk", w/"resources.zip")
        sources = sorted(PKG.glob("*.java")) + list((w/"gen").rglob("R.java"))
        run(java, "com.sun.tools.javac.Main", "-encoding", "UTF-8", "-source", "8", "-target", "8",
            "-classpath", android, "-d", w/"classes", *sources)
        with zipfile.ZipFile(w/"classes.jar", "w", zipfile.ZIP_DEFLATED) as z:
            for p in sorted((w/"classes").rglob("*.class")):
                z.write(p, p.relative_to(w/"classes").as_posix())
        run(java, "-Xmx2G", "-cp", d8, "com.android.tools.r8.D8", "--min-api", "26",
            "--lib", android, "--output", w/"dex", w/"classes.jar")
        with zipfile.ZipFile(w/"resource.apk", "a", zipfile.ZIP_DEFLATED) as z:
            for p in sorted((w/"dex").glob("classes*.dex")):
                z.write(p, p.name)
        run(zipalign, "-f", "4", w/"resource.apk", w/"aligned.apk")
        if args.keystore:
            output = dest / "WatchPush-v1.7-rebuilt.apk"
            cmd = [java, "-jar", signer, "sign", "--ks", Path(args.keystore).resolve(), "--ks-key-alias",
                   args.alias, "--ks-pass", "env:WATCHPUSH_KS_PASS"]
            if os.environ.get("WATCHPUSH_KEY_PASS"):
                cmd += ["--key-pass", "env:WATCHPUSH_KEY_PASS"]
            run(*cmd, "--v4-signing-enabled", "false", "--out", w/"signed.apk", w/"aligned.apk")
            run(java, "-jar", signer, "verify", "--verbose", "--print-certs", w/"signed.apk")
            run(zipalign, "-c", "4", w/"signed.apk")
            shutil.copy2(w/"signed.apk", output)
        else:
            output = dest / "WatchPush-v1.7-unsigned.apk"
            run(zipalign, "-c", "4", w/"aligned.apk")
            shutil.copy2(w/"aligned.apk", output)
            print("Unsigned APK: cannot be installed until signed with an appropriate key.")
        with zipfile.ZipFile(output) as z:
            if z.testzip() is not None or "classes.dex" not in z.namelist():
                raise SystemExit("APK verification failed.")
    print("Output:", output)

if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--sdk", help="Android SDK root")
    p.add_argument("--build-tools", default="35.0.0")
    p.add_argument("--out", default=str(ROOT/"build"))
    p.add_argument("--keystore", help="Owner-held Android app signing keystore; omitted = unsigned")
    p.add_argument("--alias", help="Keystore alias")
    build(p.parse_args())
