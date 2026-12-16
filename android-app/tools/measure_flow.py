"""Measure an already-running internal or release build. Never taps the device or reads track names."""
import argparse
import csv
import json
import math
import subprocess
import time
from xml.etree import ElementTree

PACKAGES = {"internal": "com.zagruzchik.app.internal", "release": "com.zagruzchik.app"}


def summary(values):
    samples = sorted(v for v in values if v > 0)
    if not samples:
        return {"count": 0}

    def percentile(p):
        return round(samples[math.ceil(p * len(samples)) - 1], 2)

    return {"count": len(samples), "p50_ms": percentile(.5), "p95_ms": percentile(.95),
            "max_ms": round(samples[-1], 2)}


def frames(raw, hz):
    durations = []
    missed = 0
    for section in raw.split("---PROFILEDATA---")[1::2]:
        for row in csv.DictReader(section.strip().splitlines()):
            try:
                start = int(row["IntendedVsync"])
                end = int(row["FrameCompleted"])
                if int(row["Flags"]) or not 0 < start < end < 2**63 - 1:
                    continue
                deadline = int(row.get("FrameDeadline") or 0)
            except (ValueError, KeyError, TypeError):
                continue
            if not start < deadline < start + 1_000_000_000:
                deadline = start + round(1_000_000_000 / hz)
            durations.append((end - start) / 1_000_000)
            missed += int(end > deadline)
    return dict(summary(durations), late=missed,
                late_percent=round(missed * 100 / len(durations), 3) if durations else None)


def starts(xml):
    report = {}
    for field in ElementTree.fromstring(xml).findall("string"):
        key = field.get("name")
        if key not in {"true-true", "true-false", "false-true", "false-false"}:
            continue
        network, ready = key.split("-")
        label = ("vpn" if network == "true" else "direct") + ("_buffer" if ready == "true" else "_resolve")
        report[label] = summary(int(n) for n in (field.text or "").split(",") if n.isdigit())
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial")
    parser.add_argument("--variant", choices=PACKAGES, default="internal")
    parser.add_argument("--hz", type=int, choices=[60, 90, 120, 144], required=True)
    parser.add_argument("--seconds", type=int, default=15)
    args = parser.parse_args()
    if not 1 <= args.seconds <= 3600:
        parser.error("--seconds must be between 1 and 3600")
    adb = ["adb"] + (["-s", args.serial] if args.serial else [])

    def shell(*cmd):
        return subprocess.check_output(adb + ["shell", *cmd], text=True, timeout=20)

    package = PACKAGES[args.variant]
    def process():
        try:
            return shell("pidof", package).strip()
        except subprocess.CalledProcessError:
            return ""

    initial = process()
    if not initial:
        parser.error(f"Start {package} first.")
    shell("dumpsys", "gfxinfo", package, "reset")
    time.sleep(args.seconds)
    same_process = process() == initial
    result = frames(shell("dumpsys", "gfxinfo", package, "framestats"), args.hz) if same_process else None
    report = {"model": shell("getprop", "ro.product.model").strip(),
              "api": shell("getprop", "ro.build.version.sdk").strip(),
              "package": package, "same_process": same_process,
              "fallback_hz": args.hz, "recent_frames": result}
    if args.variant == "internal" and same_process:
        try:
            xml = shell("run-as", package, "cat", "shared_prefs/starts13.xml")
            report["recent_player_starts"] = starts(xml)
        except (subprocess.CalledProcessError, ElementTree.ParseError):
            report["recent_player_starts"] = None
    print(json.dumps(report, ensure_ascii=False, indent=2))
    if not result or not result["count"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
