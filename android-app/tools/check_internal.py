"""Validate a built internal APK and produce a small JSON receipt without credentials."""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

from importlib.util import spec_from_file_location, module_from_spec

root = Path(__file__).resolve().parents[1]
spec = spec_from_file_location("verify_update", root / "verify-update.py")
verify = module_from_spec(spec)
spec.loader.exec_module(verify)


def check(condition, message):
    if not condition:
        raise ValueError(message)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("build_tools", type=Path)
    args = parser.parse_args()
    build = root / "app/build"
    apk = build / "outputs/apk/debug/app-debug.apk"
    package, version, certs = verify.describe(apk, args.build_tools)
    check(package == "com.zagruzchik.app.internal" and version == 220, "Unexpected variant")
    check("017d34904706ef088195bf2ce3a15b30a021d67fd295e8b20392ce728dd9c9cb" not in certs, "Exposed signer")
    meta = subprocess.check_output([args.build_tools / "aapt", "dump", "badging", apk], text=True)
    check("application-label:'SoundAura 14 Dev'" in meta, "Incorrect launcher label")
    check("sdkVersion:'24'" in meta, "Minimum SDK changed")
    with ZipFile(apk) as archive:
        abis = {n.split("/")[1] for n in archive.namelist() if n.startswith("lib/") and n.endswith(".so")}
        check(abis == {"armeabi-v7a", "arm64-v8a"}, "Unexpected ABI")
        check(not any(n.endswith((".jks", ".keystore", "signing.local.properties")) for n in archive.namelist()),
              "Signing material in archive")
    manifest = subprocess.check_output(
        [args.build_tools / "aapt", "dump", "xmltree", apk, "AndroidManifest.xml"], text=True)
    for value in ["android.media.browse.MediaBrowserService", "androidx.media3.session.MediaLibraryService",
                  "com.google.android.gms.car.application", package + ".files"]:
        check(value in manifest, "Missing manifest entry " + value)
    suites = [ElementTree.parse(p).getroot() for p in
              (build / "test-results/testDebugUnitTest").glob("TEST-*.xml")]
    check(any(s.get("name", "").endswith(".Release14Test") for s in suites), "Missing 14.0 tests")
    totals = {field: sum(int(s.get(field)) for s in suites) for field in ("tests", "errors", "skipped", "failures")}
    check(not any(totals[k] for k in ("errors", "skipped", "failures")), "Incomplete test run")
    sha = hashlib.sha256()
    with apk.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            sha.update(chunk)
    print(json.dumps(dict(package=package, versionCode=version, bytes=apk.stat().st_size, sha256=sha.hexdigest(),
                          abis=sorted(abis), suites=len(suites), **totals), indent=2))


if __name__ == "__main__":
    main()
