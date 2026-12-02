"""The host's playout logic as plain arithmetic, so it can be run in virtual time and compared rule against rule.

This is the same algorithm as android/.../Player2.java (and the Phase 3 rule it replaced), without audio: it only
decides, for each frame period, what would be played and how old that sound is. Feeding it a recorded sequence of
packet arrivals answers "what would this rule have done on that link" in seconds instead of hours.

Terms
    frame q            the q-th frame the earbud captured (unwrapped sequence number)
    x(q)               arrival time minus q * frame: how the link (and the clock difference) placed that packet
    queue              decoded sound waiting to be played, in ms
    delay              when a sound is played, minus when the earbud captured it

Rules
    "frames"   Phase 3: correct only by inserting or dropping whole frames
    "resample" Phase 4: play up to 0.4 % faster or slower; whole frames only for large errors
    "fixed"    no correction at all (shows what clock drift does when nothing compensates)
"""
from __future__ import annotations

import math
from dataclasses import dataclass, field

import numpy as np


@dataclass
class Playout:
    frame_ms: float = 10.0
    rule: str = "resample"
    pct: float = 0.99                 # share of recent packets the hold should cover
    safety_ms: float = 3.0
    initial_hold_ms: float = 40.0
    fec: bool = False                 # packets carry a copy of the previous frame
    cap_ms: float = 60.0              # the hold never follows the link beyond this much over the quickest packets
    window_ms: float = 10000.0        # how far back the hold looks
    frame_scaled: bool = False        # True: the rule as it was before 2026-12-01 (window of 1024 packets, thresholds in frames)
    plc_limit_ms: float = 60.0        # after this long without real data, output is silence
    burst_once: bool = False          # EXPERIMENT (2026-12-02, not in the SDK): packets that a stall held back and then
                                      # delivered together count as one late packet in the hold statistics, not as many
    burst_gap_ms: float = 50.0        # a burst starts after at least this long without a packet...
    burst_spacing_ms: float = 2.0     # ...and goes on while packets follow each other this closely
    last_arrival: float = -1e9
    in_burst: bool = False

    trim: float = 0.0                 # slow part of the speed correction: converges to the clock difference
    play_q: int = -1
    next_due: float = 0.0
    ratio: float = 1.0
    last_control: float = -1e9
    pending_insert: int = 0
    missing_run: int = 0
    have: set = field(default_factory=set)
    recent: list = field(default_factory=list)
    stats: dict = field(default_factory=lambda: {k: 0 for k in (
        "played", "plc", "fec", "silence", "late", "inserted", "dropped", "never_arrived")})
    delays: list = field(default_factory=list)      # (time, delay ms)
    control: list = field(default_factory=list)     # (time, hold ms, error ms, ratio ppm)
    t0: float = 0.0                   # first arrival; for 6 s after it, whole frames are given back sooner
    capture_time = None               # function q -> true time the frame's first sample was captured

    def offer(self, q: int, arrival: float):
        if self.play_q < 0:
            self.play_q, self.next_due = q, arrival + self.initial_hold_ms
            self.t0 = arrival
        gap = arrival - self.last_arrival
        self.last_arrival = max(self.last_arrival, arrival)
        if self.burst_once and gap > self.burst_gap_ms:
            self.in_burst = True                                     # first of a possible burst: counted
            self.recent.append(arrival - q * self.frame_ms)
        elif self.burst_once and self.in_burst and gap <= self.burst_spacing_ms:
            pass                                                     # held back by the same stall: not counted again
        else:
            self.in_burst = False
            self.recent.append(arrival - q * self.frame_ms)
        keep = 1024 if self.frame_scaled else int(min(8192, max(256, self.window_ms / self.frame_ms)))   # 10 s of packets, whatever the frame length
        if len(self.recent) > keep:
            del self.recent[:len(self.recent) - keep]
        if q < self.play_q:
            self.stats["late"] += 1
        else:
            self.have.add(q)

    def _decode_next(self) -> float:
        """Take the next frame (or a substitute). Returns the true time the sound in it was captured."""
        if self.pending_insert > 0:
            self.pending_insert -= 1
            self.stats["inserted"] += 1
            return self.capture_time(self.play_q)
        q = self.play_q
        if q in self.have:
            self.have.discard(q)
            self.stats["played"] += 1
            self.missing_run = 0
        elif self.fec and (q + 1) in self.have:
            self.stats["fec"] += 1
            self.missing_run = 0
        elif self.missing_run * self.frame_ms < self.plc_limit_ms:
            self.stats["plc"] += 1
            self.missing_run += 1
        else:
            self.stats["silence"] += 1
            self.missing_run += 1
        self.play_q += 1
        return self.capture_time(q)

    def tick(self, now: float):
        """Play one frame, at time `now` (call when now >= next_due).

        One frame is decoded per tick, and the tick period itself is what stretches: frame / ratio. The decoded frame
        is resampled to exactly fill that period, so nothing is left over between ticks and the hold is not blurred
        by a fraction of a frame. (A first design kept the tick period fixed and resampled out of a queue; whatever
        fraction of a frame sat in that queue was extra delay, half a frame on average.)
        """
        playout_p = self.next_due - self.play_q * self.frame_ms      # frame q is taken at playout_p + q * frame
        if now - self.last_control >= 500 and len(self.recent) >= 100:
            self.last_control = now
            ordered = sorted(self.recent)
            slow = ordered[min(len(ordered) - 1, int(len(ordered) * self.pct))]
            fast = ordered[int(len(ordered) * 0.05)]
            slow = min(slow, fast + self.cap_ms)                     # a long stall is concealed, not followed
            error = playout_p - (slow + self.safety_ms)              # positive: holding more than needed
            if self.rule == "resample":
                insert_below = -0.75 * self.frame_ms if self.frame_scaled else -7.5      # thresholds in ms, not frames
                drop_above = 2.5 * self.frame_ms + 10 if self.frame_scaled else 35.0
                drop_settling = 1.5 * self.frame_ms if self.frame_scaled else 15.0
                most = 8 if self.frame_scaled else 40 / self.frame_ms
                if error < insert_below:
                    self.pending_insert += int(min(most, math.ceil(-error / self.frame_ms)))
                elif error > drop_above or (now - self.t0 < 6000 and error > drop_settling):
                    self.have.discard(self.play_q)
                    self.play_q += 1
                    self.stats["dropped"] += 1
                else:
                    # the steady part follows the clock difference; the proportional part removes the error
                    self.trim += 0.02 * max(-1.0, min(1.0, error)) * 1e-4
                    self.trim = max(-0.002, min(0.002, self.trim))
                    self.ratio = 1.0 + self.trim + max(-0.003, min(0.003, error * 0.0003))
            elif self.rule == "frames":
                if error < -self.frame_ms / 2:
                    self.pending_insert += int(min(8, round(-error / self.frame_ms)))
                elif error > self.frame_ms * 1.5:
                    self.have.discard(self.play_q)
                    self.play_q += 1
                    self.stats["dropped"] += 1
            self.control.append((now, playout_p - fast, error, (self.ratio - 1) * 1e6))
        captured = self._decode_next()
        self.delays.append((now, now - captured))
        self.next_due += self.frame_ms / self.ratio


def run(arrivals: np.ndarray, capture, frame_ms: float, **kw) -> Playout:
    """arrivals[q] = time packet q reached the host (nan = never). capture(q) = when the earbud captured frame q."""
    p = Playout(frame_ms=frame_ms, **kw)
    p.capture_time = capture
    order = [(a, q) for q, a in enumerate(arrivals) if not math.isnan(a)]
    order.sort()
    p.stats["never_arrived"] = int(np.isnan(arrivals).sum())
    i, end = 0, order[-1][0]
    p.offer(order[0][1], order[0][0])
    i = 1
    while p.next_due < end:
        while i < len(order) and order[i][0] <= p.next_due:
            p.offer(order[i][1], order[i][0])
            i += 1
        p.tick(p.next_due)
    return p


def summarise(p: Playout) -> dict:
    d = np.array(p.delays)
    t, age = d[:, 0] / 60000, d[:, 1]
    third = len(age) // 3
    slope = float(np.polyfit(t, age, 1)[0]) if len(age) > 10 else 0.0
    slots = len(age)
    s = dict(p.stats)
    c = np.array(p.control) if p.control else np.zeros((1, 4))
    return {"minutes": round(float(t[-1] - t[0]), 1),
            "delay_p50": round(float(np.percentile(age, 50)), 1), "delay_p95": round(float(np.percentile(age, 95)), 1),
            "delay_p99": round(float(np.percentile(age, 99)), 1), "delay_max": round(float(age.max()), 1),
            "delay_thirds": [round(float(np.median(age[i * third:(i + 1) * third])), 1) for i in range(3)],
            "delay_growth_ms_per_hour": round(slope * 60, 2),
            "hold_p50": round(float(np.median(c[:, 1])), 1), "ratio_ppm_mean": round(float(c[:, 3].mean())),
            "ratio_ppm_max": round(float(np.abs(c[:, 3]).max())),
            **s,
            "silence_percent": round(100 * s["silence"] / slots, 4),
            "not_original_percent": round(100 * (s["plc"] + s["fec"] + s["silence"] + s["inserted"]) / slots, 4),
            "whole_frame_edits": s["inserted"] + s["dropped"]}
