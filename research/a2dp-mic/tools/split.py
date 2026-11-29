"""Can the earbuds keep full-quality music AND give us their microphone, if two hosts share the work?

  PC    -> earbuds : music profile only (A2DP, stereo, full quality). The PC never touches the mic.
  phone <- earbuds : hands-free microphone only, relayed to this PC over USB by split.html.

Whether the earbuds allow both at once is up to their firmware; this finds out. The check a wearer
can make by ear: the PC plays beeps alternately in the left and right ear. Call mode is mono, so if
left/right survive the moment the phone opens the microphone, the music link is still the real one.
"""
import ctypes, json, os, queue, shutil, subprocess, threading, time, tkinter as tk, wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlparse

import numpy as np
import sounddevice as sd

from clicks import ClickDetector, SR

HERE = Path(__file__).parent
PORT, VERSION = 8766, "split1"
ADB = os.environ.get("OVERTOOTH_ADB", "adb")
PRIVATE = HERE.resolve().parents[2] / "private" / "a2dp-mic"
S = {"text": "準備中…", "open": False, "started": None, "tab": None, "mic": None}
micq, kept = queue.Queue(), []
PRIVATE.mkdir(parents=True, exist_ok=True)
out = open(PRIVATE / f"split_{time.strftime('%H%M%S')}.log", "w", encoding="utf-8")


def log(*a):
    s = " ".join(str(x) for x in a)
    print(s, flush=True)
    out.write(s + "\n")
    out.flush()


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_GET(self):
        name, ctype = ("split_worklet.js", "text/javascript") if self.path.startswith("/split_worklet.js") else ("split.html", "text/html; charset=utf-8")
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write((HERE / name).read_bytes())

    def do_POST(self):
        u = urlparse(self.path)
        raw = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if u.path == "/mic":
            if f"tab={S['tab']}" in u.query:
                micq.put(np.frombuffer(raw, np.int16).astype(np.float32) / 32768)
            return self.reply({})
        try:
            data = json.loads(raw or b"{}")
        except ValueError:
            return self.reply({"text": "このタブは使っていません。閉じてください", "open": False})
        if u.path == "/start" and data.get("v") == VERSION and not S["started"]:
            S["started"], S["tab"] = data, data["tab"]
        mine = data.get("tab") == S["tab"]
        if mine and u.path == "/micinfo":
            S["mic"] = data
        self.reply({"text": S["text"] if mine else "このタブは使っていません。閉じてください", "open": S["open"] and mine})

    def reply(self, obj):
        body = json.dumps(obj).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(body)


class Beeps:
    """Left ear: a low beep. Half a second later, right ear: a higher beep. Repeats every second."""

    def __init__(self):
        dev = next(i for i, d in enumerate(sd.query_devices())
                   if "Redmi Buds" in d["name"] and d["max_output_channels"] == 2
                   and "WASAPI" in sd.query_hostapis(d["hostapi"])["name"])
        self.on, self.n, self.sr = False, 0, 48000
        self.stream = sd.OutputStream(device=dev, samplerate=self.sr, channels=2, callback=self.cb)
        self.stream.start()

    def cb(self, outdata, frames, t, status):
        i = self.n + np.arange(frames)
        self.n += frames
        outdata[:] = 0
        if not self.on:
            return
        tt = (i % self.sr) / self.sr
        for ch, (t0, f) in enumerate(((0.0, 660.0), (0.5, 880.0))):
            x = tt - t0
            env = np.clip(np.minimum(x, 0.18 - x) / 0.012, 0, 1)        # 12 ms fades, no clicks
            outdata[:, ch] = 0.06 * env * np.sin(2 * np.pi * f * x)

    def close(self):
        self.on = False
        time.sleep(0.2)
        self.stream.stop()


def adb(*args, timeout=10):
    try:
        return subprocess.run([ADB, *args], capture_output=True, text=True, timeout=timeout).stdout.strip()
    except subprocess.TimeoutExpired:
        return "(adb timed out)"


def pc_volume():
    try:
        from pycaw.pycaw import AudioUtilities
        for d in AudioUtilities.GetAllDevices():
            if d.FriendlyName and "Redmi Buds" in d.FriendlyName and "ヘッドホン" in d.FriendlyName and d.EndpointVolume:
                return float(d.EndpointVolume.GetMasterVolumeLevelScalar())
    except Exception:
        pass
    return None


def play_pause():
    ctypes.windll.user32.keybd_event(0xB3, 0, 0, 0)
    ctypes.windll.user32.keybd_event(0xB3, 0, 2, 0)


def main():
    if shutil.which(ADB) is None:
        raise SystemExit("Set OVERTOOTH_ADB or add Android platform-tools to PATH.")
    threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever, daemon=True).start()
    log("adb reverse:", adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}"))
    adb("shell", "am", "start", "-n", "com.android.chrome/com.google.android.apps.chrome.Main",
        "-a", "android.intent.action.VIEW", "-d", f"http://localhost:{PORT}/?t={int(time.time())}")
    vol = pc_volume()
    log("PC volume:", vol)
    beeps, det = Beeps(), ClickDetector()
    st = {"stage": "wait", "t": time.time(), "answer": None, "clicks": 0, "flash": 0.0, "seen": 0, "samples": 0}

    root = tk.Tk()
    root.title("高音質のままマイクを使えるか？")
    root.geometry("940x520+180+120")
    root.attributes("-topmost", True)
    text = tk.Label(root, font=("Yu Gothic UI", 21, "bold"), wraplength=880, justify="center")
    text.pack(expand=True, fill="both", padx=20, pady=16)
    info = tk.Label(root, text="", font=("Yu Gothic UI", 14))
    info.pack(pady=(0, 6))
    row = tk.Frame(root)
    row.pack(pady=(0, 8))
    answers = [("sep", "左右べつべつに聞こえる（さっきと同じ）"), ("mono", "両耳で同時に鳴る・こもった音になった"), ("none", "音が聞こえなくなった")]
    btns = [tk.Button(row, text=label, font=("Yu Gothic UI", 14), command=lambda k=key: st.update(answer=k)) for key, label in answers]
    tk.Button(root, text="おわる", font=("Yu Gothic UI", 13), command=root.destroy).pack(pady=(0, 12))

    def go(stage):
        st["stage"], st["t"] = stage, time.time()
        log(f"stage -> {stage}")

    def tick():
        now, age = time.time(), time.time() - st["t"]
        while not micq.empty():
            blk = micq.get()
            kept.append(blk)
            st["samples"] += len(blk)
            if det.feed(blk):
                st["clicks"] += 1
                st["flash"] = now + 1.0
                log(f"KACHI-KACHI #{st['clicks']} (stage {st['stage']})")
                if st["stage"] == "live":
                    play_pause()
        for e in det.log[st["seen"]:]:
            log(f"   sound at {e[0]:7.2f}s  {e[1]:4d} ms  peak {e[2]:.3f}  bright {e[3]:.2f}  {'click' if e[4] else 'other'}")
        st["seen"] = len(det.log)
        mic = "まだ" if not st["samples"] else f"{st['samples'] / SR:.0f} 秒ぶん受信"
        info.config(text=f"スマホ経由のマイク：{mic}　／　カチカチ検出 {st['clicks']} 回")

        if st["stage"] == "wait":
            if vol is not None and vol > 0.6:
                text.config(text=f"PCの音量が {round(vol * 100)}% です。60% 以下に下げてから、この窓を閉じてやり直してください")
            else:
                text.config(text="① スマホのBluetooth設定で「Redmi Buds 6 Lite」をタップして接続\n　（PCとの接続は切らない。イヤホンは両耳につけたまま）\n\n② スマホのChromeのページで「開始」を押す")
            S["text"] = "スマホのBluetooth設定で「Redmi Buds 6 Lite」を接続してから、「開始」を押してください"
            if S["started"]:
                beeps.on = True
                go("reference")
            elif age > 420:
                log("RESULT: nobody pressed start")
                root.destroy()
                return
        elif st["stage"] == "reference":
            S["text"] = "PCの画面を見てください"
            text.config(text=f"いま PC から、左耳 → 右耳 と交互に「ピッ」と鳴らしています。\nこれが高音質（ステレオ）のときの聞こえ方です。\n\nあと {max(0, 7 - age):.0f} 秒で、スマホからイヤホンのマイクを開きます")
            if age > 7:
                S["open"] = True
                go("opening")
        elif st["stage"] == "opening":
            text.config(text="スマホからイヤホンのマイクを開いています…")
            if S["mic"] or age > 10:
                log("mic info from phone:", json.dumps(S["mic"], ensure_ascii=False))
                for b in btns:
                    b.pack(side="left", padx=6)
                go("ask")
        elif st["stage"] == "ask":
            label = (S["mic"] or {}).get("label", "不明")
            text.config(text=f"スマホがマイクを開きました（{label}）。\n\nいま「ピッ」は、どう聞こえますか？\n（歯をカチカチすると、下の検出回数が増えるはずです）")
            if st["answer"]:
                log("ANSWER:", st["answer"], "| clicks so far:", st["clicks"], "| mic seconds:", round(st["samples"] / SR, 1))
                beeps.on = False
                for b in btns:
                    b.pack_forget()
                go("live" if st["answer"] == "sep" else "end")
        elif st["stage"] == "live":
            left = 150 - age
            text.config(text=("✅ カチカチ！ → 再生/一時停止" if now < st["flash"] else "成功！ 高音質のままマイクが使えています。\n\nPCで音楽を流して、歯を「カチカチ」してみてください"),
                        fg="#16a34a" if now < st["flash"] else "#111827")
            info.config(text=info.cget("text") + f"　／　残り {left:.0f} 秒")
            if left <= 0:
                log(f"RESULT: split works; {st['clicks']} double-clicks")
                root.destroy()
                return
        elif st["stage"] == "end":
            text.config(text="わかりました。記録しました。\nこの窓は数秒で閉じます")
            if age > 4:
                log(f"RESULT: split does not keep stereo (answer {st['answer']})")
                root.destroy()
                return
        root.after(20, tick)

    root.after(300, tick)
    root.mainloop()
    S["open"] = False
    S["text"] = "おわりました。このタブは閉じてOKです"
    beeps.close()
    if kept:
        x = np.concatenate(kept)
        with wave.open(str(PRIVATE / "split_mic.wav"), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(SR)
            w.writeframes((np.clip(x, -1, 1) * 32767).astype(np.int16).tobytes())
        log(f"saved {len(x) / SR:.1f} s of microphone audio; peak {np.abs(x).max():.3f}")
    log("final: stage", st["stage"], "answer", st["answer"], "clicks", st["clicks"])
    time.sleep(0.6)


if __name__ == "__main__":
    main()
