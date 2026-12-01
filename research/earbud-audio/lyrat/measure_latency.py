"""Summarize a saved LyraT UART trace. This tool never opens a serial port."""

import argparse
from collections import defaultdict
import json
import math
from pathlib import Path
import re

TX = re.compile(r"\bOTD_TX age_est_us=(\d+) frame_ms=(10|20|40) seq=(\d+)\b")
DONE = re.compile(r"\bOTD_DONE age_est_us=(\d+)\b")
COUNTERS = re.compile(r"\botd_stop missed=(\d+) pcm_drop=(\d+) tx_drop=(\d+) expired=(\d+) encode_error=(\d+)\b")


def summary(values, threshold_us):
    if not values:
        return None
    ordered = sorted(values)

    def index(percentile):
        return ordered[math.ceil(len(ordered) * percentile) - 1]

    return {
        "count": len(ordered),
        "p50_us": index(0.50),
        "p95_us": index(0.95),
        "p99_us": index(0.99),
        "max_us": ordered[-1],
        "within_threshold": sum(value <= threshold_us for value in ordered),
    }


def analyze(lines, threshold_us=30000):
    modes = defaultdict(list)
    done = []
    counters = [0] * 5
    closed = 0
    for line in lines:
        if match := TX.search(line):
            modes[int(match[2])].append(int(match[1]))
        elif match := DONE.search(line):
            done.append(int(match[1]))
        elif match := COUNTERS.search(line):
            closed += 1
            for i, value in enumerate(match.groups()):
                counters[i] += int(value)
    return {
        "threshold_us": threshold_us,
        "submit_by_frame_ms": {mode: summary(times, threshold_us) for mode, times in sorted(modes.items())},
        "spp_completion_estimate": summary(done, threshold_us),
        "closed_sessions": closed,
        "session_counters": dict(zip(("missing", "pcm_drops", "tx_drops", "expired", "encode_errors"), counters)),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("uart_log", type=Path, help="A local copy of the development-board log")
    parser.add_argument("--threshold-us", type=int, default=30000)
    args = parser.parse_args()
    if args.threshold_us <= 0:
        parser.error("--threshold-us must be positive")
    with args.uart_log.open(encoding="utf-8", errors="replace") as source:
        result = analyze(source, args.threshold_us)
    if not result["submit_by_frame_ms"]:
        parser.exit(2, "No firmware submission records were found. Build with OTD_TRACE enabled.\n")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
