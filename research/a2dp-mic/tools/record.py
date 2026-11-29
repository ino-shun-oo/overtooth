"""Guided recording from the earbuds' own microphone (16 kHz hands-free channel).

A window walks the wearer through teeth clicks and the sounds they must not be confused with.
Saves teeth.wav and teeth.json (where each instruction began) in private/a2dp-mic. Nothing leaves this PC.
"""
import json, threading, time, tkinter as tk, wave
from pathlib import Path

import numpy as np
import sounddevice as sd

PRIVATE = Path(__file__).resolve().parents[3] / "private" / "a2dp-mic"
SR = 16000
STEPS = [
    ("quiet", "何もせず、じっとしてください", 4),
    ("click1", "歯を「カチッ」と1回ずつ、ゆっくり鳴らしてください\n（5回くらい）", 9),
    ("click2", "「カチカチ」と2回続けて鳴らす、を\n間をあけて4回やってください", 11),
    ("speech", "普通にしゃべってください\n（あいうえお、今日の天気など）", 6),
    ("chew", "口をもぐもぐ動かす・つばを飲み込む", 6),
    ("cough", "咳ばらいを2〜3回", 5),
    ("move", "首を振る・うなずく・イヤホンに軽く触る", 6),
    ("tongue", "舌を「コッ」と鳴らしてください（4回くらい）", 7),
    ("music", "PCで音楽を流してください\n（通話モードの音質を聞いてみて）", 14),
    ("music_click", "音楽を流したまま、\n「カチカチ」を間をあけて4回", 11),
]


def main():
    dev = next(i for i, d in enumerate(sd.query_devices())
               if "Redmi Buds" in d["name"] and d["max_input_channels"] > 0
               and "WASAPI" in sd.query_hostapis(d["hostapi"])["name"])
    blocks, marks, state = [], [], {"n": 0, "run": False, "done": False}

    def cb(indata, frames, t, status):
        if state["run"]:
            blocks.append(indata[:, 0].copy())
            state["n"] += frames

    root = tk.Tk()
    root.title("歯カチカチ録音")
    root.geometry("900x420+200+150")
    root.attributes("-topmost", True)
    text = tk.Label(root, text="イヤホンを両耳につけて、準備ができたら「開始」を押してください\n（約80秒。録音中は音楽が通話音質になります）",
                    font=("Yu Gothic UI", 24, "bold"), wraplength=840, justify="center")
    text.pack(expand=True, fill="both", padx=20, pady=20)
    info = tk.Label(root, text="", font=("Yu Gothic UI", 16))
    info.pack(pady=(0, 10))
    btn = tk.Button(root, text="開始", font=("Yu Gothic UI", 22, "bold"), width=10)
    btn.pack(pady=(0, 20))

    def run():
        with sd.InputStream(device=dev, samplerate=SR, channels=1, dtype="float32", callback=cb):
            time.sleep(1.0)                                    # let the earbuds switch to the hands-free channel
            state["run"] = True
            for k, (name, msg, sec) in enumerate(STEPS):
                marks.append((state["n"], name))
                end = time.time() + sec
                while time.time() < end:
                    left = end - time.time()
                    root.after(0, lambda m=msg, l=left, k=k: (text.config(text=m), info.config(text=f"{k + 1} / {len(STEPS)}　あと {l:.0f} 秒")))
                    time.sleep(0.1)
            state["run"] = False
        x = np.concatenate(blocks) if blocks else np.zeros(0, np.float32)
        PRIVATE.mkdir(parents=True, exist_ok=True)
        with wave.open(str(PRIVATE / "teeth.wav"), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(SR)
            w.writeframes((np.clip(x, -1, 1) * 32767).astype(np.int16).tobytes())
        (PRIVATE / "teeth.json").write_text(json.dumps({"sr": SR, "marks": marks, "n": int(len(x))}))
        print(f"saved {len(x) / SR:.1f} s", flush=True)
        state["done"] = True
        root.after(0, lambda: (text.config(text="録音おわり！ ありがとう\n（このウィンドウは自動で閉じます）"), info.config(text="")))
        root.after(2500, root.destroy)

    def start():
        btn.pack_forget()
        threading.Thread(target=run, daemon=True).start()

    btn.config(command=start)
    root.after(420000, lambda: None if state["run"] or state["done"] else root.destroy())   # give up after 7 min idle
    root.mainloop()
    print("RESULT:", "recorded" if state["done"] else "window closed before finishing", flush=True)


if __name__ == "__main__":
    main()
