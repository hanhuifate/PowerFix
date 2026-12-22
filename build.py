from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile
import argparse
import hashlib
import subprocess
from tunnel_lib import tunnel_libraries

ROOT = Path(__file__).resolve().parent
DEPS = ROOT / "third_party"
AARS = (
    "libadb-android-3.1.1",
    "spake2-android-2.2.1",
    "conscrypt-android-2.10.0",
    "tesseract4android-4.9.0",
)
JARS = (
    "bcprov-jdk15to18-1.81.jar",
    "bcpkix-jdk15to18-1.81.jar",
    "bcutil-jdk15to18-1.81.jar",
    "annotation-jvm-1.9.1.jar",
)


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
        if hashlib.sha256((DEPS / dep).read_bytes()).hexdigest()!=digest:
            raise ValueError(f"Unexpected OCR dependency: {dep}")
    build_tools = sdk / "build-tools/35.0.1"
    android_jar = sdk / "platforms/android-35/android.jar"
    aapt = build_tools / "aapt2.exe"
    zipalign = build_tools / "zipalign.exe"

    with TemporaryDirectory(prefix="powerfix-build-") as tmp:
        work = Path(tmp)
        archives = []
        native_libraries = tunnel_libraries(DEPS)
        for name in AARS:
            with ZipFile(DEPS / (name + ".aar")) as aar:
                archive = work / (name + ".jar")
                archive.write_bytes(aar.read("classes.jar"))
                archives.append(archive)
                native_libraries.extend((path.removeprefix("jni/"), aar.read(path))
                                        for path in aar.namelist() if path.startswith(("jni/arm64-v8a/","jni/x86_64/")) and path.endswith(".so"))
        for name in JARS:
            archive = work / name
            write_classes(DEPS / name, archive)
            archives.append(archive)

        classes = work / "classes"
        classes.mkdir()
        compiled_resources = work / "resources.zip"
        apk = work / "app.apk"
        generated = work / "generated"
        run(aapt, "compile", "--dir", ROOT / "res", "-o", compiled_resources)
        run(aapt, "link", "-I", android_jar, "--manifest", ROOT / "AndroidManifest.xml",
            "--java", generated, "-o", apk, compiled_resources)
        overrides = sorted((DEPS / "libadb_overrides").rglob("*.java"))
        sources = sorted((ROOT / "src").rglob("*.java")) + sorted(generated.rglob("*.java"))
        javac = ("javac.exe", "-encoding", "UTF-8", "--release", "8",
                 "-cp", ";".join(map(str, [android_jar, *archives])), "-d", classes)
        run(*javac, *overrides, *sources)

        if test:
            test_classes = work / "host-tests"
            test_classes.mkdir()
            tests = sorted((ROOT / "tests").glob("*Test.java"))
            cp = ";".join(map(str, [test_classes, classes, android_jar, *archives]))
            run("javac.exe", "-encoding", "UTF-8", "--release", "8", "-cp", cp,
                "-d", test_classes, *tests)
            for source in tests:
                run("java.exe", "-cp", cp, "com.operit.powerfix." + source.stem)

        # Remove the original class families replaced by PowerFix's source overrides.
        old_adb, *libs = archives
        filtered_adb = work / "libadb-without-overrides.jar"
        replacement = {source.stem for source in overrides}
        with ZipFile(old_adb) as original, ZipFile(filtered_adb, "w", ZIP_DEFLATED) as filtered:
            for name in original.namelist():
                cls = Path(name)
                if (name.startswith("io/github/muntashirakon/adb/") and cls.parent.as_posix() == "io/github/muntashirakon/adb"
                        and cls.stem.split("$", 1)[0] in replacement):
                    continue
                filtered.writestr(name, original.read(name))

        dex = work / "dex"
        dex.mkdir()
        app_jar = work / "app.jar"
        with ZipFile(app_jar, "w", ZIP_DEFLATED) as app:
            for path in sorted(classes.rglob("*.class")):
                app.write(path, path.relative_to(classes).as_posix())
        run("java.exe", "-cp", build_tools / "lib/d8.jar", "com.android.tools.r8.D8",
            "--min-api", "24", "--release", "--lib", android_jar, "--output", dex, app_jar, filtered_adb, *libs)

        with ZipFile(apk, "a") as archive:
            archive.write(ROOT / "assets/phone-tools.json", "assets/phone-tools.json", compress_type=ZIP_DEFLATED)
            for lang in ("eng", "chi_sim"):
                archive.write(DEPS / "tessdata" / (lang + ".traineddata"), "assets/tessdata/"+lang+".traineddata", compress_type=ZIP_DEFLATED)
            relay = (ROOT / "assets/xiaoai-relay.sh").read_bytes().replace(b"\r\n", b"\n")
            archive.writestr("assets/xiaoai-relay.sh", relay, compress_type=ZIP_DEFLATED)
            for path in sorted(dex.glob("classes*.dex")):
                archive.write(path, path.name, compress_type=ZIP_DEFLATED)
            for name, content in native_libraries:
                archive.writestr("lib/" + name, content, compress_type=ZIP_DEFLATED if name.endswith(("libpf_tunnel.so","libtesseract.so","libjpeg.so","libpngx.so","libleptonica.so")) else ZIP_STORED)
            for path in sorted((DEPS / "licenses").glob("*")):
                if path.is_file():
                    archive.write(path, "assets/licenses/" + path.name, compress_type=ZIP_DEFLATED)
        run(zipalign, "-f", "-P", "16", "4", apk, output)
        run(zipalign, "-c", "-P", "16", "4", output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Build a locally signable PowerFix APK on Windows.")
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--test", action="store_true", help="Run the host tests before packaging")
    args = parser.parse_args()
    build(args.sdk.resolve(), args.output.resolve(), args.test)
    print("APK SHA-256:", hashlib.sha256(args.output.read_bytes()).hexdigest())
