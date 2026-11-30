"""How much of the radio's time each way of carrying the microphone needs. Calculation only.

Bluetooth Classic divides time into 625 microsecond slots, 1600 per second. The central device
(the phone) may start a packet only in even slots; the earbud may answer only in the slot right
after a packet addressed to it. So the unit that matters is the slot, not the bit.

Packet sizes below are the Core Specification's baseband table (Vol 2, Part B, 6.5 and 6.7) written
down from memory. Cross-checked in this project only for DH5 = 339 and EV3 = 30; treat the rest as
"to be confirmed against the spec" before quoting them elsewhere.

    python airtime.py
"""
from __future__ import annotations

import math

SLOTS_PER_SECOND = 1600
#            name: (max user bytes, slots)
ACL = {"DM1": (17, 1), "DH1": (27, 1), "2-DH1": (54, 1), "3-DH1": (83, 1),
       "DH3": (183, 3), "2-DH3": (367, 3), "3-DH3": (552, 3),
       "DH5": (339, 5), "2-DH5": (679, 5), "3-DH5": (1021, 5)}
L2CAP_HEADER = 4
RFCOMM_OVERHEAD = 5 + 2          # address, control, length (1 or 2), FCS; plus OTD's 2-byte length prefix
OTD_HEADER = 8
T_POLL_DEFAULT = 40              # slots: longest the central may leave the earbud unpolled, by default


def smallest_packet(user_bytes: int, table=ACL) -> tuple[str, int]:
    fits = [(slots, cap, name) for name, (cap, slots) in table.items() if cap >= user_bytes]
    slots, _, name = min(fits)
    return name, slots


def music(bitrate=328000, frame_bytes=119, samples_per_frame=128, rate=44100, link_mtu=679) -> dict:
    """A2DP SBC the way phones send it: as many frames as fit one 5-slot packet."""
    frames = (link_mtu - L2CAP_HEADER - 12 - 1) // frame_bytes           # RTP header 12, SBC payload header 1
    per_second = rate / (samples_per_frame * frames)
    return {"frames_per_packet": frames, "bytes": L2CAP_HEADER + 13 + frames * frame_bytes,
            "packets_per_second": per_second, "slots_per_second": per_second * (5 + 1),
            "return_slots_per_second": per_second}


def uplink(frame_ms: int, bitrate: int, transport: str, media_returns: float, per=0.0) -> dict:
    """OTD: one Opus frame per packet, sent by the earbud in a return slot."""
    payload = math.ceil(bitrate * frame_ms / 8000)
    size = payload + OTD_HEADER + L2CAP_HEADER + (RFCOMM_OVERHEAD if transport == "rfcomm" else 0)
    name, slots = smallest_packet(size)
    rate = 1000 / frame_ms / (1 - per)
    # Best case: the earbud's data packet replaces the empty acknowledgement it already sends after
    # each music packet. Only uplink packets beyond that number need a slot pair of their own.
    extra = max(0.0, rate - media_returns)
    best = extra * (1 + slots) + min(rate, media_returns) * (slots - 1)
    # Worst case: none coincide; every uplink packet costs a poll from the phone plus the answer.
    worst = rate * (1 + slots)
    return {"bytes_in_baseband_packet": size, "packet": name, "packets_per_second": rate,
            "slots_best": best, "slots_worst": worst}


def esco(name: str) -> dict:
    """HFP voice links: slots reserved in both directions every interval, plus a retransmission window."""
    interval, window = {"HV3 (SCO, CVSD)": (6, 0), "2-EV3 S4 (eSCO, CVSD)": (12, 4), "2-EV3 T2 (eSCO, mSBC)": (12, 4)}[name]
    return {"min": SLOTS_PER_SECOND * 2 / interval, "max": SLOTS_PER_SECOND * (2 + window) / interval}


def latency(frame_ms: int, depth: int, wait_ms: float) -> dict:
    lookahead = 6.5                                  # libopus, application=voip (2.5 with restricted-lowdelay)
    return {"frame": frame_ms, "codec_lookahead": lookahead, "wait_for_slot_worst": wait_ms,
            "jitter_buffer": depth * frame_ms, "total_worst": frame_ms + lookahead + wait_ms + depth * frame_ms}


def pct(slots: float) -> str:
    return f"{100 * slots / SLOTS_PER_SECOND:5.1f}%"


def main():
    m = music()
    print("Music alone (A2DP, SBC 328 kbit/s, 2-DH5)")
    print(f"  {m['frames_per_packet']} frames per packet, {m['bytes']} bytes, {m['packets_per_second']:.1f} packets/s"
          f"  ->  {pct(m['slots_per_second'])} of all slots; the earbud answers {m['return_slots_per_second']:.0f} times/s")
    print()
    print("Microphone as a voice link next to it (what HFP does)")
    for name in ("HV3 (SCO, CVSD)", "2-EV3 S4 (eSCO, CVSD)", "2-EV3 T2 (eSCO, mSBC)"):
        e = esco(name)
        print(f"  {name:24} reserves {pct(e['min'])} to {pct(e['max'])}   music + voice: "
              f"{pct(m['slots_per_second'] + e['min'])} to {pct(m['slots_per_second'] + e['max'])}")
    print()
    print("Microphone as OTD packets on the same link (Opus, one frame per packet)")
    print("  frame  bitrate  transport  baseband packet     packets/s   extra slots best .. worst    music + mic worst")
    rows = []
    for frame_ms in (10, 20):
        for bitrate in (16000, 24000, 32000):
            for transport in ("l2cap", "rfcomm"):
                u = uplink(frame_ms, bitrate, transport, m["return_slots_per_second"])
                rows.append((frame_ms, bitrate, transport, u))
                print(f"  {frame_ms:3} ms  {bitrate // 1000:2} kbit  {transport:6}     {u['bytes_in_baseband_packet']:3} B in {u['packet']:6}"
                      f"    {u['packets_per_second']:5.0f}      {pct(u['slots_best'])} .. {pct(u['slots_worst'])}"
                      f"          {pct(m['slots_per_second'] + u['slots_worst'])}")
    print()
    print("With 10% of packets needing a resend (uplink only, 20 ms, 24 kbit, L2CAP)")
    u = uplink(20, 24000, "l2cap", m["return_slots_per_second"], per=0.10)
    print(f"  {u['packets_per_second']:.1f} packets/s, extra slots {pct(u['slots_best'])} .. {pct(u['slots_worst'])}")
    print()
    print("Designed microphone delay, worst case, milliseconds")
    music_gap = 1000 / m["packets_per_second"]
    for frame_ms, depth, wait, label in ((10, 2, music_gap, "rides on music acknowledgements"),
                                         (20, 2, music_gap, "rides on music acknowledgements"),
                                         (20, 2, T_POLL_DEFAULT * 0.625, "music paused, default poll interval"),
                                         (10, 2, 2 * 0.625 * 2, "phone polls as soon as it can")):
        l = latency(frame_ms, depth, wait)
        print(f"  {frame_ms:2} ms frames, buffer {depth}: {l['frame']} + {l['codec_lookahead']} + {l['wait_for_slot_worst']:.1f} + {l['jitter_buffer']}"
              f" = {l['total_worst']:.1f}   ({label})")
    return m, rows


if __name__ == "__main__":
    main()
