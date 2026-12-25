from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile
import argparse
import hashlib
import os
import subprocess
import sys

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parent
DEPS = REPO / "third_party"
sys.path.insert(0, str(REPO))
from tunnel_lib import tunnel_libraries

AARS = ("tesseract4android-4.9.0",)
JARS = ()


def exe(build_tools, name):
    win = build_tools / (name + ".exe")
    unix = build_tools / name
    return win if win.exists() else unix


def java_cmd(name):
    return name + (".exe" if os.name == "nt" else "")


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def write_classes(source, output):
    with ZipFile(source) as original, ZipFile(output, "w", ZIP_DEFLATED) as classes:
        for name in original.namelist():
            if name.endswith(".class") and not name.startswith("META-INF/") and not name.endswith("module-info.class"):
                classes.writestr(name, original.read(name))


def build(sdk, output, test=False):
    for dep, digest in {
        "tesseract4android-4.9.0.aar": "bce5d6413a1a5ae3d7240033fbbc851ba3217d0a08d9769400e17a077f42cb2a",
        "tessdata/eng.traineddata": "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2",
        "tessdata/chi_sim.traineddata": "a5fcb6f0db1e1d6d8522f39db4e848f05984669172e584e8d76b6b3141e1f730",
    }.items():
        if hashlib.sha256((DEPS / dep).read_bytes()).hexdigest() != digest:
            raise ValueError(f"Unexpected OCR dependency: {dep}")
    build_tools = sdk / "build-tools/35.0.1"
    android_jar = sdk / "platforms/android-35/android.jar"
    aapt = exe(build_tools, "aapt2")
    zipalign = exe(build_tools, "zipalign")

    with TemporaryDirectory(prefix="phonemcp-build-") as tmp:
        work = Path(tmp)
        archives = []
        native_libraries = tunnel_libraries(DEPS)
        for name in AARS:
            with ZipFile(DEPS / (name + ".aar")) as aar:
                archive = work / (name + ".jar")
                archive.write_bytes(aar.read("classes.jar"))
                archives.append(archive)
                native_libraries.extend((path.removeprefix("jni/"), aar.read(path))
                                        for path in aar.namelist() if path.startswith(("jni/arm64-v8a/", "jni/x86_64/")) and path.endswith(".so"))
        classes = work / "classes"
        classes.mkdir()
        compiled_resources = work / "resources.zip"
        apk = work / "app.apk"
        generated = work / "generated"
        run(aapt, "compile", "--dir", ROOT / "res", "-o", compiled_resources)
        run(aapt, "link", "-I", android_jar, "--manifest", ROOT / "AndroidManifest.xml",
            "--java", generated, "-o", apk, compiled_resources)
        sources = sorted((ROOT / "src").rglob("*.java")) + sorted(generated.rglob("*.java"))
        cp = os.pathsep.join(map(str, [android_jar, *archives]))
        run(java_cmd("javac"), "-encoding", "UTF-8", "--release", "8", "-cp", cp, "-d", classes, *sources)

        if test:
            test_classes = work / "host-tests"
            test_classes.mkdir()
            tests = sorted((ROOT / "tests").glob("*Test.java"))
            tcp = os.pathsep.join(map(str, [test_classes, classes, android_jar, *archives]))
            run(java_cmd("javac"), "-encoding", "UTF-8", "--release", "8", "-cp", tcp, "-d", test_classes, *tests)
            for source in tests:
                run(java_cmd("java"), "-cp", tcp, "com.operit.phonemcp." + source.stem)

        dex = work / "dex"
        dex.mkdir()
        app_jar = work / "app.jar"
        with ZipFile(app_jar, "w", ZIP_DEFLATED) as app:
            for path in sorted(classes.rglob("*.class")):
                app.write(path, path.relative_to(classes).as_posix())
        run(java_cmd("java"), "-cp", build_tools / "lib/d8.jar", "com.android.tools.r8.D8",
            "--min-api", "24", "--release", "--lib", android_jar, "--output", dex, app_jar, *archives)

        with ZipFile(apk, "a") as archive:
            archive.write(ROOT / "assets/phone-tools.json", "assets/phone-tools.json", compress_type=ZIP_DEFLATED)
            for lang in ("eng", "chi_sim"):
                archive.write(DEPS / "tessdata" / (lang + ".traineddata"), "assets/tessdata/" + lang + ".traineddata", compress_type=ZIP_DEFLATED)
            for path in sorted(dex.glob("classes*.dex")):
                archive.write(path, path.name, compress_type=ZIP_DEFLATED)
            for name, content in native_libraries:
                archive.writestr("lib/" + name, content, compress_type=ZIP_DEFLATED if name.endswith(("libpf_tunnel.so", "libtesseract.so", "libjpeg.so", "libpngx.so", "libleptonica.so")) else ZIP_STORED)
            for path in sorted((DEPS / "licenses").glob("*")):
                if path.is_file():
                    archive.write(path, "assets/licenses/" + path.name, compress_type=ZIP_DEFLATED)
        run(zipalign, "-f", "-P", "16", "4", apk, output)
        run(zipalign, "-c", "-P", "16", "4", output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Build the standalone Phone MCP plugin APK.")
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--test", action="store_true")
    args = parser.parse_args()
    build(args.sdk.resolve(), args.output.resolve(), args.test)
    print("APK SHA-256:", hashlib.sha256(args.output.read_bytes()).hexdigest())
