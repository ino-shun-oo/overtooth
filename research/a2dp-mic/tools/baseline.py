"""Baseline, never measured so far: on this PC alone, what happens to stereo playback when the
earbuds' microphone is opened?

The PC plays beeps alternately in the left and right ear, then opens the earbuds' microphone and
asks the wearer what they hear. It also records, as far as Windows will say, the format of the
earbuds' playback endpoint before and after, and counts teeth clicks to prove the mic is live.
"""
import json, queue, time, tkinter as tk
from pathlib import Path

import numpy as np
import sounddevice as sd

from clicks import ClickDetector, SR
from split import Beeps, log, pc_volume

HERE = Path(__file__).parent


def endpoint_formats():
    """Mix format Windows currently reports for each earbud endpoint (name -> 'ch x rate')."""
    out = {}
    try:
        import comtypes
        from pycaw.pycaw import AudioUtilities
        from pycaw.api.audioclient import IAudioClient
        for d in AudioUtilities.GetAllDevices():
            if not (d.FriendlyName and "Redmi Buds" in d.FriendlyName) or "Active" not in str(d.state):
                continue
            try:
                client = d._dev.Activate(IAudioClient._iid_, comtypes.CLSCTX_ALL, None).QueryInterface(IAudioClient)
                f = client.GetMixFormat().contents
                out[d.FriendlyName] = f"{f.nChannels} ch x {f.nSamplesPerSec} Hz"
            except Exception as e:
                out[d.FriendlyName] = f"(no format: {type(e).__name__})"
    except Exception as e:
        out["error"] = repr(e)
    return out


def main():
    vol = pc_volume()
    log("PC volume:", vol)
    log("endpoint formats before:", json.dumps(endpoint_formats(), ensure_ascii=False))
    mic_dev = next(i for i, d in enumerate(sd.query_devices())
                   if "Redmi Buds" in d["name"] and d["max_input_channels"] > 0
                   and "WASAPI" in sd.query_hostapis(d["hostapi"])["name"])
    beeps, det, q = Beeps(), ClickDetector(), queue.Queue()
    st = {"stage": "ready", "t": time.time(), "answer": None, "clicks": 0, "mic": None, "samples": 0, "peak": 0.0}

    root = tk.Tk()
    root.title("基準の計測：PCだけでマイクを開くと音はどうなる？")
    root.geometry("940x500+180+120")
    root.attributes("-topmost", True)
    text = tk.Label(root, font=("Yu Gothic UI", 21, "bold"), wraplength=880, justify="center")
    text.pack(expand=True, fill="both", padx=20, pady=16)
    info = tk.Label(root, text="", font=("Yu Gothic UI", 14))
    info.pack(pady=(0, 6))
    row = tk.Frame(root)
    row.pack(pady=(0, 8))
    start = tk.Button(row, text="開始", font=("Yu Gothic UI", 18, "bold"), width=10, command=lambda: go("reference"))
    start.pack()
    answers = [("sep", "左右べつべつに聞こえる（さっきと同じ）"), ("mono", "両耳で同時に鳴る・こもった音になった"), ("none", "音が聞こえなくなった")]
    btns = [tk.Button(row, text=label, font=("Yu Gothic UI", 14), command=lambda k=key: st.update(answer=k)) for key, label in answers]

    def go(stage):
        st["stage"], st["t"] = stage, time.time()
        log(f"stage -> {stage}")

    def tick():
        age = time.time() - st["t"]
        while not q.empty():
            blk = q.get()
            st["samples"] += len(blk)
            st["peak"] = max(st["peak"], float(np.abs(blk).max()))
            if det.feed(blk):
                st["clicks"] += 1
        info.config(text="" if st["mic"] is None else f"マイク：{st['samples'] / SR:.0f} 秒ぶん受信　／　カチカチ検出 {st['clicks']} 回")
        if st["stage"] == "ready":
            text.config(text="イヤホンを両耳につけて（PCにつないだまま）、\n音楽は止めてから「開始」を押してください" if not (vol and vol > 0.6)
                        else f"PCの音量が {round(vol * 100)}% です。60% 以下に下げてから、やり直してください")
        elif st["stage"] == "reference":
            start.pack_forget()
            beeps.on = True
            text.config(text=f"左耳 → 右耳 と交互に「ピッ」と鳴らしています。\nこれが高音質（ステレオ）のときの聞こえ方です。\n\nあと {max(0, 7 - age):.0f} 秒で、PCがイヤホンのマイクを開きます")
            if age > 7:
                st["mic"] = sd.InputStream(device=mic_dev, samplerate=SR, channels=1, dtype="float32", blocksize=160,
                                           callback=lambda indata, n, t, s: q.put(indata[:, 0].copy()))
                st["mic"].start()
                go("settle")
        elif st["stage"] == "settle":
            text.config(text="PCがイヤホンのマイクを開きました…")
            if age > 2.5:
                log("endpoint formats with mic open:", json.dumps(endpoint_formats(), ensure_ascii=False))
                for b in btns:
                    b.pack(side="left", padx=6)
                go("ask")
        elif st["stage"] == "ask":
            text.config(text="いま「ピッ」は、どう聞こえますか？\n\n（答える前に、歯を「カチカチ」と1〜2回鳴らしてみてください）")
            if st["answer"]:
                log("ANSWER:", st["answer"], "| clicks:", st["clicks"], "| mic seconds:", round(st["samples"] / SR, 1), "| mic peak:", round(st["peak"], 3))
                for b in btns:
                    b.pack_forget()
                st["mic"].stop()
                st["mic"].close()
                go("after")
        elif st["stage"] == "after":
            text.config(text="マイクを閉じました。\n音が元に戻るか、数秒聞いていてください")
            if age > 5:
                log("endpoint formats after closing mic:", json.dumps(endpoint_formats(), ensure_ascii=False))
                log("RESULT: baseline done, answer", st["answer"])
                root.destroy()
                return
        if st["stage"] == "ready" and age > 420:
            log("RESULT: nobody pressed start")
            root.destroy()
            return
        root.after(20, tick)

    root.after(200, tick)
    root.mainloop()
    beeps.close()
    log("final: stage", st["stage"], "answer", st["answer"], "clicks", st["clicks"])


if __name__ == "__main__":
    main()
