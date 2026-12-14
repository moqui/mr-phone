"""Replay the v0.1.2 launcher packaging step and compare the signed release payload."""
import argparse
import hashlib
import os
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("original", type=Path, help="original release build before launcher update")
parser.add_argument("optimized", type=Path, help="original optimized binary resources (.ap_)")
parser.add_argument("linked", type=Path, help="updated linked proto resources (.ap_)")
parser.add_argument("release", type=Path, help="published v0.1.2 APK")
parser.add_argument("--tools", required=True, type=Path, help="Android build-tools directory")
args = parser.parse_args()


def check(path, expected):
    with path.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
            raise SystemExit(f"Unexpected v0.1.2 input: {path}")


def launcher(name):
    return name.startswith("res/mipmap-") or name.endswith("/phone_velvet.xml")


def merge(original, update, output, table, data):
    with ZipFile(original) as base, ZipFile(update) as icons, ZipFile(output, "w") as out:
        for entry in base.infolist():
            if entry.filename != table:
                out.writestr(entry.filename, base.read(entry), compress_type=entry.compress_type)
        out.writestr(table, data)
        for name in icons.namelist():
            if launcher(name):
                out.writestr(name, icons.read(name))


check(args.original, "245358ccf41aa2107710b8c87b4b0b02f5f56e55c8341e75e163bb5de095c4d9")
check(args.optimized, "4abd24b5ff14952c338e5462000ae3584724fb90621a72e7d3ecd530cb58a6b7")
check(args.linked, "f39ccbeface44fcb6d6322ea2d833a5849160851e4b310ab27cd21e96ab7fb56")
check(args.release, "ae78b6f6aafdcf178816f2343833fb8426808fcee6d6550598b0d9908b4e350e")
cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
jars = [next((cache / dep).glob("*/*.jar")) for dep in (
    "com.android.tools.build/aapt2-proto/9.3.1-15703166",
    "com.google.protobuf/protobuf-java/4.33.6",
)]
convert = [args.tools / "aapt2", "convert", "--output-format"]
with tempfile.TemporaryDirectory(dir=args.original.parent) as directory:
    work = Path(directory)
    proto, table, merged = work / "original.apk", work / "resources.pb", work / "merged.apk"
    binary, unsigned, aligned = work / "merged.ap_", work / "unsigned.apk", work / "aligned.apk"
    subprocess.run([*convert, "proto", "-o", proto, args.optimized], check=True)
    subprocess.run(["java", "-Xmx192m", "-cp", os.pathsep.join(map(str, jars)),
                    Path(__file__).with_name("Icon.java"), proto, args.linked, table], check=True)
    merge(proto, args.linked, merged, "resources.pb", table.read_bytes())
    subprocess.run([*convert, "binary", "-o", binary, merged], check=True)
    with ZipFile(binary) as resources:
        merge(args.original, binary, unsigned, "resources.arsc", resources.read("resources.arsc"))
    subprocess.run([args.tools / "zipalign", "-P", "16", "4", unsigned, aligned], check=True)
    subprocess.run([args.tools / "apksigner", "verify", args.release], check=True)
    signatures = {"META-INF/MOBILE.SF", "META-INF/MOBILE.RSA", "META-INF/MANIFEST.MF"}
    with ZipFile(aligned) as rebuilt, ZipFile(args.release) as release:
        if sorted(rebuilt.namelist() + list(signatures)) != sorted(release.namelist()):
            raise SystemExit("APK file list changed")
        for name in rebuilt.namelist():
            if rebuilt.read(name) != release.read(name):
                raise SystemExit(f"Payload differs: {name}")
        print(f"All {len(rebuilt.namelist())} payload entries match v0.1.2")
