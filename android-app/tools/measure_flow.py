"""Measure an already-running internal build. Never taps the device or reads track names."""
import argparse
import csv
import json
import math
import subprocess
import time
from xml.etree import ElementTree

PACKAGE = "com.zagruzchik.app.internal"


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
    parser.add_argument("--hz", type=int, choices=[60, 90, 120, 144], required=True)
    parser.add_argument("--seconds", type=int, default=15)
    args = parser.parse_args()
    if not 1 <= args.seconds <= 3600:
        parser.error("--seconds must be between 1 and 3600")
    adb = ["adb"] + (["-s", args.serial] if args.serial else [])

    def shell(*cmd):
        return subprocess.check_output(adb + ["shell", *cmd], text=True, timeout=20)

    if not shell("pidof", PACKAGE).strip():
        parser.error("Start SoundAura 14 Dev first.")
    shell("dumpsys", "gfxinfo", PACKAGE, "reset")
    time.sleep(args.seconds)
    result = frames(shell("dumpsys", "gfxinfo", PACKAGE, "framestats"), args.hz)
    report = {"model": shell("getprop", "ro.product.model").strip(),
              "api": shell("getprop", "ro.build.version.sdk").strip(),
              "fallback_hz": args.hz, "recent_frames": result}
    try:
        xml = shell("run-as", PACKAGE, "cat", "shared_prefs/starts13.xml")
        report["recent_player_starts"] = starts(xml)
    except (subprocess.CalledProcessError, ElementTree.ParseError):
        report["recent_player_starts"] = None
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
