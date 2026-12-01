"""Summarize Pi timing estimates and optionally a private Android host report."""

import argparse
from bisect import bisect_right
from collections import defaultdict
import json
import math
from pathlib import Path
import re

TX = re.compile(r"\bOTD_TX session=(\d+) stream=(\d+) frame_ms=(\d+) seq=(\d+) "
                r"age_us=(\d+) interval_us=(\d+) queue=(\d+)")
CLOSE = re.compile(r"\bOTD_CLOSE .+ capture_gap=(\d+) pcm_drop=(\d+) tx_drop=(\d+) "
                   r"expired=(\d+) encode_err=(\d+) xrun=(\d+) blocked=(\d+)")
MEDIA = re.compile(r"\bOTD_MEDIA_ROUTE codec=(aac|sbc|sbc_xq|unknown)")
LOSS = ("capture_gap", "pcm_drop", "tx_drop", "expired", "encode_error", "alsa_xruns", "socket_blocks")


def finite(value):
    return isinstance(value, (float, int)) and math.isfinite(value)


def percentiles(values):
    data = sorted(value for value in values if finite(value))
    if not data:
        return None

    def at(p):
        return round(data[math.ceil(len(data) * p) - 1], 3)

    return {"count": len(data), "p50": at(0.5), "p95": at(0.95), "p99": at(0.99), "max": round(data[-1], 3)}


def pi_metrics(lines):
    modes = defaultdict(lambda: {"age": [], "interval": [], "queue": []})
    totals = [0] * len(LOSS)
    count, close_count, media_down = 0, 0, 0
    codecs = set()
    for line in lines:
        if match := TX.search(line):
            _, _, mode, _, age, interval, queue = map(int, match.groups())
            if mode not in (10, 20, 40):
                continue
            entry = modes[mode]
            entry["age"].append(age / 1000)
            if interval:
                entry["interval"].append(interval / 1000)
            entry["queue"].append(queue)
        elif match := CLOSE.search(line):
            totals = [prior + int(value) for prior, value in zip(totals, match.groups())]
            close_count += 1
        elif match := MEDIA.search(line):
            codecs.add(match[1])
        elif "OTD_MEDIA_DOWN" in line:
            media_down += 1
        elif "OTD_OPEN " in line:
            count += 1
    return {
        "rfcomm_connections": count,
        "closed_sessions": close_count,
        "closed_session_counters": dict(zip(LOSS, totals)),
        "a2dp_route_changes_down": media_down,
        "a2dp_reported_codecs": sorted(codecs),
        "pi_submit_estimate_by_frame_ms": {
            mode: {"capture_to_kernel_submit_ms": percentiles(d["age"]),
                   "submit_interval_ms": percentiles(d["interval"]),
                   "queued_encoded_frames": percentiles(d["queue"]),
                   "at_most_30_ms": sum(age <= 30 for age in d["age"])}
            for mode, d in sorted(modes.items())
        },
    }


def telemetry(records):
    if not records:
        return {}
    cpus = defaultdict(list)
    memory = defaultdict(list)
    for previous, sample in zip(records, records[1:]):
        elapsed = sample["seconds"] - previous["seconds"]
        for unit, row in sample["units"].items():
            baseline = previous["units"].get(unit, {})
            if elapsed > 0 and "CPUUsageNSec" in row and "CPUUsageNSec" in baseline:
                difference = row["CPUUsageNSec"] - baseline["CPUUsageNSec"]
                if difference >= 0:
                    cpus[unit].append(100 * difference / (elapsed * 1e9))
    for sample in records:
        for unit, values in sample["units"].items():
            if "MemoryCurrent" in values:
                memory[unit].append(values["MemoryCurrent"] / (1024 * 1024))
    return {
        "cpu_pct_of_one_core": {unit: percentiles(values) for unit, values in cpus.items()},
        "cgroup_memory_mib": {unit: percentiles(values) for unit, values in memory.items()},
        "temperature_c": percentiles(row.get("temperature_c") for row in records),
        "throttled_states": sorted({row["throttled"] for row in records if row.get("throttled")}),
    }


def receive_playback_estimate(report, arrivals, frame_ms, ages):
    # The host clocks are estimable, but per-packet playout identity is absent from draft 1.
    # Restrict the derived estimate to one uninterrupted session and received source frames.
    if report.get("sessions", 1) != 1 or not ages or not arrivals:
        return None
    size = frame_ms * 16
    starts = sorted({row[1]: row[2] for row in arrivals}.items())
    samples = [row[0] for row in starts]
    pings = report.get("pings_rtt_mid_pos", [])
    estimates = []
    for heard_s, age_ms in ages:
        heard_ms = 1000 * heard_s
        nearby = [row for row in pings if abs(row[1] - heard_ms) < 8000]
        if not nearby:
            continue
        _, center_ms, sample_index = min(nearby, key=lambda row: row[0])
        sample = sample_index + (heard_ms - age_ms - center_ms) * 16
        index = bisect_right(samples, sample) - 1
        # Exclude samples close to a frame boundary, where rounding can choose the wrong packet.
        if index >= 0 and 16 < sample - samples[index] < size - 16:
            gap = heard_ms - starts[index][1]
            if gap >= 0:
                estimates.append(gap)
    return percentiles(estimates)


def android_metrics(report):
    arrivals = report.get("series_seq_sample_arrivalms", [])
    ages = report.get("capture_to_speaker_s_ms", [])
    held = report.get("hold_trace_s_hold_target", [])
    interval, jitter = [], []
    for before, after in zip(arrivals, arrivals[1:]):
        if before[3] != after[3] or after[2] < before[2]:
            continue
        delta = after[2] - before[2]
        stamps = (after[1] - before[1]) & 0xffffffff
        interval.append(delta)
        if 0 < stamps <= 16000:
            jitter.append(abs(delta - stamps / 16))
    total, missing = report.get("packets", 0), report.get("missing_by_sequence", 0)
    first = held[:max(1, len(held) // 10)]
    last = held[-max(1, len(held) // 10):]
    frame_ms = (report.get("codec") or {}).get("frame_ms", 10)
    return {
        "packets": total,
        "missing": missing,
        "sequence_loss_pct": round(100 * missing / (total + missing), 4) if total + missing else None,
        "arrival_interval_ms": percentiles(interval),
        "packet_interval_error_ms": percentiles(jitter),
        "android_pending_output_ms": percentiles(report.get("output_pending_ms", [])),
        "android_receive_to_playout_estimate_ms": receive_playback_estimate(report, arrivals, frame_ms, ages),
        "host_clock_capture_to_speaker_estimate_ms": percentiles(row[1] for row in ages),
        "buffer_first_tenth_ms": percentiles(row[1] for row in first),
        "buffer_last_tenth_ms": percentiles(row[1] for row in last),
        "initial_connect_ms": report.get("connect_ms"),
        "reconnect_ms": percentiles(row.get("audio_back_after_ms") for row in report.get("link_losses", [])),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("journal", type=Path)
    parser.add_argument("--telemetry", type=Path)
    parser.add_argument("--android", type=Path)
    args = parser.parse_args()
    with args.journal.open(encoding="utf-8", errors="replace") as stream:
        result = {"pi": pi_metrics(stream)}
    if args.telemetry:
        with args.telemetry.open(encoding="utf-8") as stream:
            result["resources"] = telemetry([json.loads(line) for line in stream])
    if args.android:
        result["android"] = android_metrics(json.loads(args.android.read_text(encoding="utf-8")))
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
