"""Check a local Android update before distribution. Requires Android build tools."""
import argparse
import hashlib
import re
import subprocess
from pathlib import Path
from zipfile import ZipFile

def describe(apk, tools):
    with ZipFile(apk) as archive:
        corrupt = archive.testzip()
        if corrupt:
            raise ValueError(f"Broken APK entry: {corrupt}")
    cert = subprocess.check_output([tools/"apksigner","verify","--print-certs",apk], text=True)
    signers = set(re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})",cert))
    if not signers:
        raise ValueError("Signing certificate missing")
    metadata = subprocess.check_output([tools/"aapt","dump","badging",apk],text=True)
    match = re.search(r"package: name='([^']+)' versionCode='(\d+)'",metadata)
    if not match:
        raise ValueError("Cannot read package name and version code")
    return match[1], int(match[2]), signers

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("build_tools",type=Path)
    parser.add_argument("installed",type=Path)
    parser.add_argument("candidate",type=Path)
    args = parser.parse_args()
    old = describe(args.installed,args.build_tools)
    new = describe(args.candidate,args.build_tools)
    compromised = "017d34904706ef088195bf2ce3a15b30a021d67fd295e8b20392ce728dd9c9cb"
    if compromised in {cert.lower() for cert in new[2]}:
        raise SystemExit("Release blocked: historical signing key exposed. Review migration.")
    rotated = "c9961a3e348fdb19d0456262e269e2eb7999db0310b24e2ffd7759115971a9cc"
    if old[0] != "com.zagruzchik.app" or old[0] != new[0] or new[2] != {rotated}:
        raise SystemExit("Unexpected package or current signing key")
    if old[2] == {compromised}:
        # Only accept a verified transition to the pinned successor. The exposed
        # certificate alone must never authorize an arbitrary replacement.
        lineage = subprocess.check_output([args.build_tools/"apksigner", "lineage", "--in",
            args.candidate, "--print-certs", "-v"], text=True)
        chain = re.findall(r"in lineage certificate SHA-256 digest: ([0-9a-f]{64})", lineage)
        parent = lineage.split("Signer #2 in lineage", 1)[0]
        if (chain != [compromised, rotated] or
            not re.search(r"Has installed data capability\s*:\s*true", parent) or
            # Android checks PERMISSION separately when the package redeclares
            # AndroidX DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION after rotation.
            not re.search(r"Has permission capability\s*:\s*true", parent) or
            not re.search(r"Has rollback capability\s*:\s*false", parent)):
            raise SystemExit("Invalid signing lineage or migration capabilities")
    elif old[2] != new[2]:
        raise SystemExit("Package name or signing certificates changed. Review before release.")
    for lo, hi, expected in [(24, 27, compromised), (28, 32, rotated), (33, 36, rotated), (37, 37, rotated)]:
        result = subprocess.check_output([args.build_tools/"apksigner", "verify", "--print-certs",
            "--min-sdk-version", str(lo), "--max-sdk-version", str(hi), args.candidate], text=True)
        if re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})", result) != [expected]:
            raise SystemExit(f"Unexpected signer on API {lo}-{hi}")
    if new[1]<=old[1]:
        raise SystemExit("Expected a newer version code")
    sha = hashlib.sha256()
    with args.candidate.open("rb") as f:
        for block in iter(lambda:f.read(1024*1024),b""):
            sha.update(block)
    print(f"{new[0]} {old[1]} -> {new[1]} SHA-256 {sha.hexdigest()}")

if __name__=="__main__":
    main()
