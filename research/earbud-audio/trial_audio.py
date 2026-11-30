"""Generate reference tones and score local WAV captures without using any audio device."""

import argparse
from array import array
import json
import math
from pathlib import Path
import sys
import wave

LEFT_HZ = 660
RIGHT_HZ = 880
MIC_HZ = 1230
WINDOWS_PER_SECOND = 10
PCM_RATES = {8000, 16000, 44100, 48000}


def wav_samples(data):
    samples = array("h")
    samples.frombytes(data)
    if sys.byteorder != "little":
        samples.byteswap()
    return samples


def create_stimulus(path, kind, seconds):
    frequencies = (LEFT_HZ, RIGHT_HZ) if kind == "stereo" else (MIC_HZ,)
    rate = 48000
    edges = rate // 100
    frames = seconds * rate
    with path.open("xb") as output, wave.open(output, "wb") as wav:
        wav.setparams((len(frequencies), 2, rate, frames, "NONE", ""))
        for start in range(0, frames, rate):
            samples = array("h")
            for index in range(start, min(frames, start + rate)):
                envelope = min(index, frames - 1 - index, edges) / edges
                for frequency in frequencies:
                    samples.append(round(2067 * envelope * math.sin(math.tau * frequency * index / rate)))
            if sys.byteorder != "little":
                samples.byteswap()
            wav.writeframesraw(samples.tobytes())


def basis(rate, frequency):
    size = rate // WINDOWS_PER_SECOND
    angles = [math.tau * frequency * sample / rate for sample in range(size)]
    return tuple(map(math.sin, angles)), tuple(map(math.cos, angles))


def level(samples, reference):
    sine, cosine = reference
    real = sum(sample * weight for sample, weight in zip(samples, sine))
    imag = sum(sample * weight for sample, weight in zip(samples, cosine))
    amplitude = math.hypot(real, imag) * 2 / (len(samples) * 32768)
    return 20 * math.log10(max(amplitude, 1e-8))


def position(wav, channels, start, windows):
    rate = wav.getframerate()
    if wav.getnchannels() != channels or wav.getsampwidth() != 2 or rate not in PCM_RATES:
        raise ValueError(f"Expected {channels}-channel signed 16-bit PCM at 8, 16, 44.1 or 48 kHz")
    if not math.isfinite(start) or start < 0:
        raise ValueError("Capture offsets must be finite and nonnegative")
    frame = round(start * rate)
    size = rate // WINDOWS_PER_SECOND
    if frame + windows * size > wav.getnframes():
        raise ValueError("Capture does not cover the requested common interval")
    wav.setpos(frame)
    return rate, size


def score(playback, microphone, play_start, mic_start, windows, tone_floor, separation):
    totals = dict(stereo=0, mic=0, simultaneous=0, longest_gap_windows=0, clipped=0)
    gap = 0
    min_separation = None
    if windows <= 0 or not all(math.isfinite(limit) for limit in (tone_floor, separation)):
        raise ValueError("Use a positive window count and finite dB thresholds")
    with wave.open(str(playback), "rb") as speakers, wave.open(str(microphone), "rb") as mic:
        play_rate, play_size = position(speakers, 2, play_start, windows)
        mic_rate, mic_size = position(mic, 1, mic_start, windows)
        left_tone = basis(play_rate, LEFT_HZ)
        right_tone = basis(play_rate, RIGHT_HZ)
        mic_tone = basis(mic_rate, MIC_HZ)
        for _ in range(windows):
            p = wav_samples(speakers.readframes(play_size))
            m = wav_samples(mic.readframes(mic_size))
            if len(p) != play_size * 2 or len(m) != mic_size:
                raise ValueError("A capture ended prematurely")
            left, right = p[::2], p[1::2]
            left_level, right_level = level(left, left_tone), level(right, right_tone)
            channel_separation = min(left_level - level(left, right_tone), right_level - level(right, left_tone))
            if min(left_level, right_level) >= tone_floor:
                min_separation = channel_separation if min_separation is None else min(
                    min_separation, channel_separation
                )
            stereo = min(left_level, right_level) >= tone_floor and channel_separation >= separation
            has_mic = level(m, mic_tone) >= tone_floor
            totals["stereo"] += stereo
            totals["mic"] += has_mic
            totals["simultaneous"] += stereo and has_mic
            totals["clipped"] += sum(sample in (-32768, 32767) for sample in p)
            totals["clipped"] += sum(sample in (-32768, 32767) for sample in m)
            gap = 0 if stereo and has_mic else gap + 1
            totals["longest_gap_windows"] = max(totals["longest_gap_windows"], gap)

    return {
        "windows": windows, "window_ms": 100, **totals,
        "minimum_observed_separation_db": round(min_separation, 2) if min_separation is not None else None,
        "tone_floor_dbfs": tone_floor, "required_separation_db": separation,
        "all_windows_passed": totals["simultaneous"] == windows and totals["clipped"] == 0,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    generate = actions.add_parser("generate")
    generate.add_argument("kind", choices=("stereo", "mic"))
    generate.add_argument("output", type=Path)
    generate.add_argument("--seconds", type=int, default=8)
    analyze = actions.add_parser("analyze")
    analyze.add_argument("playback", type=Path)
    analyze.add_argument("microphone", type=Path)
    analyze.add_argument("--playback-start", type=float, required=True)
    analyze.add_argument("--microphone-start", type=float, required=True)
    analyze.add_argument("--windows", type=int, required=True)
    analyze.add_argument("--tone-floor-dbfs", type=float, default=-52)
    analyze.add_argument("--separation-db", type=float, default=12)
    args = parser.parse_args()
    try:
        if args.action == "generate":
            if args.seconds <= 0:
                raise ValueError("Duration must be positive")
            create_stimulus(args.output, args.kind, args.seconds)
        else:
            result = score(
                args.playback, args.microphone, args.playback_start, args.microphone_start,
                args.windows, args.tone_floor_dbfs, args.separation_db,
            )
            print(json.dumps(result, indent=2))
            return 0 if result["all_windows_passed"] else 1
    except (OSError, ValueError, wave.Error, EOFError) as error:
        parser.exit(2, f"{error}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
