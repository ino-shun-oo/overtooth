"""How much does a hole cost, and how much do concealment (PLC) and redundancy (FEC) give back? Offline.

Encodes a recording with libopus, removes frames (at random, or in pairs), decodes three ways and compares
each with the decode of the complete stream:

    silence   the missing frame is replaced by zeros (what the Phase 3 app did)
    plc       the decoder invents a continuation
    fec       the sender put a low-rate copy of each frame into the next packet; the decoder rebuilds the
              missing frame from it when the next packet is there, and falls back to plc when it is not

Measures, per condition:
    hole SNR      signal-to-error ratio over the affected frames only (dB, higher is better)
    after SNR     the same over the two frames after each hole (does the decoder recover cleanly?)
    spectrum      mean log-spectral distance over affected frames (dB, lower is better)
    click         largest sample-to-sample jump at the frame edges, relative to the clean decode (1 = no worse)

These are signal measures, not listening tests.

    python plc_eval.py --wav some_16k_mono.wav
Needs a libopus DLL that exports the small otd_* wrappers (see results/2026-11-30-phase4.md for how it was built).
"""
from __future__ import annotations

import argparse, ctypes, json, random
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
DLL = HERE.parents[1] / "private" / "duplex" / "opus-win" / "otdopus.dll"
VOIP, LOWDELAY = 2048, 2051


class Opus:
    def __init__(self, path=DLL):
        self.lib = ctypes.CDLL(str(path))
        self.lib.otd_dec_new.restype = ctypes.c_void_p
        self.lib.otd_enc_new.restype = ctypes.c_void_p
        self.lib.otd_dec.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_int, ctypes.c_void_p, ctypes.c_int, ctypes.c_int]
        self.lib.otd_enc.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p, ctypes.c_int]
        self.lib.otd_dec_free.argtypes = [ctypes.c_void_p]
        self.lib.otd_enc_free.argtypes = [ctypes.c_void_p]
        self.lib.otd_has_lbrr.argtypes = [ctypes.c_char_p, ctypes.c_int]

    def encode(self, pcm: np.ndarray, rate: int, frame_ms: int, bitrate: int, app=VOIP, fec=0, loss=0) -> list[bytes]:
        enc = ctypes.c_void_p(self.lib.otd_enc_new(rate, app, bitrate, fec, loss))
        n, out, buf = rate * frame_ms // 1000, [], ctypes.create_string_buffer(1500)
        for i in range(0, len(pcm) - n + 1, n):
            frame = np.ascontiguousarray(pcm[i:i + n], np.int16)
            size = self.lib.otd_enc(enc, frame.ctypes.data, n, buf, 1500)
            out.append(buf.raw[:size])
        self.lib.otd_enc_free(enc)
        return out

    def decode(self, frames: list[bytes | None], rate: int, frame_ms: int, how: str) -> tuple[np.ndarray, dict]:
        """how: "silence", "plc" or "fec" (fec falls back to plc). Returns the sound and what was done per kind."""
        dec = ctypes.c_void_p(self.lib.otd_dec_new(rate))
        n, out, did = rate * frame_ms // 1000, [], {"plc": 0, "fec": 0, "silence": 0}
        pcm = np.zeros(n, np.int16)
        for k, frame in enumerate(frames):
            if frame is not None:
                self.lib.otd_dec(dec, frame, len(frame), pcm.ctypes.data, n, 0)
            else:
                nxt = frames[k + 1] if k + 1 < len(frames) else None
                if how == "fec" and nxt is not None and self.lib.otd_has_lbrr(nxt, len(nxt)) > 0:
                    self.lib.otd_dec(dec, nxt, len(nxt), pcm.ctypes.data, n, 1)
                    did["fec"] += 1
                else:
                    self.lib.otd_dec(dec, None, 0, pcm.ctypes.data, n, 0)
                    if how == "silence":
                        pcm[:] = 0
                        did["silence"] += 1
                    else:
                        did["plc"] += 1
            out.append(pcm.copy())
        self.lib.otd_dec_free(dec)
        return np.concatenate(out), did


def losses(count: int, percent: float, burst: int, seed=3) -> set[int]:
    rng, gone, k = random.Random(seed), set(), 10
    while k < count - 10:
        if rng.random() * 100 < percent / burst:
            gone.update(range(k, k + burst))
            k += burst + 4                                   # leave room so "after" frames are clean
        else:
            k += 1
    return gone


def snr(ref: np.ndarray, got: np.ndarray) -> float:
    err = np.sum((ref.astype(np.float64) - got) ** 2)
    return float(10 * np.log10((np.sum(ref.astype(np.float64) ** 2) + 1) / (err + 1)))


def lsd(ref: np.ndarray, got: np.ndarray) -> float:
    w = np.hanning(len(ref))
    a = 20 * np.log10(np.abs(np.fft.rfft(ref * w)) + 30)
    b = 20 * np.log10(np.abs(np.fft.rfft(got * w)) + 30)
    return float(np.sqrt(np.mean((a - b) ** 2)))


def evaluate(opus: Opus, voice: np.ndarray, rate: int, frame_ms: int, percent: float, burst: int) -> list[dict]:
    n, rows = rate * frame_ms // 1000, []
    plain = opus.encode(voice, rate, frame_ms, 24000)
    with_fec = opus.encode(voice, rate, frame_ms, 32000, fec=1, loss=10)
    low = opus.encode(voice, rate, frame_ms, 24000, app=LOWDELAY)
    gone = losses(len(plain), percent, burst)
    for label, stream, how in (("silence, 24k", plain, "silence"), ("plc, 24k", plain, "plc"),
                               ("plc, 24k low-delay", low, "plc"), ("fec+plc, 32k", with_fec, "fec")):
        clean, _ = opus.decode(stream, rate, frame_ms, "plc")
        holed = [None if k in gone else f for k, f in enumerate(stream)]
        got, did = opus.decode(holed, rate, frame_ms, how)
        active = [k for k in sorted(gone) if np.sqrt(np.mean(clean[k * n:(k + 1) * n].astype(np.float64) ** 2)) > 200]
        if not active:
            continue
        ref = np.concatenate([clean[k * n:(k + 1) * n] for k in active])
        out = np.concatenate([got[k * n:(k + 1) * n] for k in active])
        after = [k + j for k in active for j in (1, 2) if k + j not in gone]
        ref2 = np.concatenate([clean[k * n:(k + 1) * n] for k in after])
        out2 = np.concatenate([got[k * n:(k + 1) * n] for k in after])
        edge = lambda x, k: abs(int(x[k * n]) - int(x[k * n - 1]))
        click = np.mean([edge(got, k) + edge(got, k + 1) for k in active]) / max(1.0, np.mean([edge(clean, k) + edge(clean, k + 1) for k in active]))
        rows.append({"method": label, "frame_ms": frame_ms, "loss_percent": percent, "burst": burst,
                     "frames_lost": len(gone), "lost_with_sound": len(active), "did": did,
                     "hole_snr_db": round(snr(ref, out), 1), "after_snr_db": round(snr(ref2, out2), 1),
                     "spectrum_db": round(float(np.mean([lsd(clean[k * n:(k + 1) * n], got[k * n:(k + 1) * n]) for k in active])), 1),
                     "click": round(float(click), 2),
                     "bytes_per_frame": round(float(np.mean([len(f) for f in stream])), 1)})
    return rows


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--wav", help="16 kHz mono recording; a synthetic voice is used if omitted")
    ap.add_argument("--save", help="write the table as JSON")
    args = ap.parse_args()
    if args.wav:
        from pc_earbud import load_voice
        voice = load_voice(args.wav, 16000)
    else:
        from sim_duplex import voice_pcm
        voice = voice_pcm(16000, 60.0)
    opus, table = Opus(), []
    print(f"{'method':22} {'frame':>5} {'loss':>5} {'burst':>5} {'lost':>5} | {'hole SNR':>8} {'after SNR':>9} {'spectrum':>8} {'click':>6} | did")
    for frame_ms in (10, 20):
        for percent, burst in ((1, 1), (3, 1), (10, 1), (3, 2), (10, 3)):
            for r in evaluate(opus, voice, 16000, frame_ms, percent, burst):
                table.append(r)
                print(f"{r['method']:22} {r['frame_ms']:>3}ms {r['loss_percent']:>4}% {r['burst']:>5} {r['lost_with_sound']:>5} | "
                      f"{r['hole_snr_db']:>6} dB {r['after_snr_db']:>7} dB {r['spectrum_db']:>6} dB {r['click']:>6} | {r['did']}")
    if args.save:
        Path(args.save).write_text(json.dumps(table, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
