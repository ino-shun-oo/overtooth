"""Render the Overtooth brand images in docs/assets/brand from HTML with headless Chrome.

    python docs/assets/brand/source/build_brand.py [--chrome PATH]

The mark (two overlapping rings: the two ears, and two things at once) and the colors come from the Showcase app
(research/overtooth-android/showcase). Text is set in LINE Seed JP from the Showcase's bundled fonts. Every image is
drawn at twice its size and scaled down. Outputs: banner, approach and components in light and dark, the GitHub social
preview, and the wordmark. The ring mark itself is the hand-written logo-mark.svg next to the outputs.
"""

import argparse
import shutil
import subprocess
import tempfile
from pathlib import Path

from PIL import Image

HERE = Path(__file__).resolve().parent
OUT = HERE.parent
ROOT = OUT.parents[2]
FONTS = ROOT / "research" / "overtooth-android" / "showcase" / "src" / "main" / "res" / "font"

THEMES = {
    "light": dict(bg="#F5F7FB", surface="#FFFFFF", line="#E2E6EE", ink="#111827", soft="#5E6A7E",
                  teal="#0B9E86", indigo="#3F5BD9", amber="#B96E00", tealSoft="#E3F4F0", indigoSoft="#E8ECFB",
                  amberSoft="#FBF0DF"),
    "dark": dict(bg="#0A0D14", surface="#121722", line="#232C3D", ink="#E9EDF5", soft="#97A3B8",
                 teal="#4FE3C1", indigo="#6C8CFF", amber="#FFB454", tealSoft="#13302C", indigoSoft="#1A2240",
                 amberSoft="#2E2414"),
}


def css(t):
    face = lambda w, f: f"@font-face{{font-family:Seed;font-weight:{w};src:url('{(FONTS / f).as_uri()}')}}"
    return (face(400, "line_seed_jp_regular.ttf") + face(700, "line_seed_jp_bold.ttf") +
            face(800, "line_seed_jp_extrabold.ttf") +
            f"""*{{box-sizing:border-box;margin:0}}html,body{{background:{t['bg']};color:{t['ink']};font-family:Seed,sans-serif}}
            .soft{{color:{t['soft']}}}""")


def rings(t, size):
    """The Showcase mark: two rings, stroke 6 on a 108 grid, centers 16 apart."""
    return f"""<svg width="{size}" height="{size * 0.62:.0f}" viewBox="28 37 52 34" xmlns="http://www.w3.org/2000/svg">
      <circle cx="46" cy="54" r="13" fill="none" stroke="{t['teal']}" stroke-width="6"/>
      <circle cx="62" cy="54" r="13" fill="none" stroke="{t['indigo']}" stroke-width="6"/></svg>"""


def wordmark(t, px):
    return f"""<div style="display:flex;align-items:center;gap:{px * .32:.0f}px">{rings(t, px * 1.9)}
      <div style="font-weight:700;font-size:{px}px;letter-spacing:-.01em;line-height:1">overtooth</div></div>"""


def banner(t):
    arcs = f"""<svg width="300" height="220" viewBox="0 0 300 220" xmlns="http://www.w3.org/2000/svg" fill="none" stroke-linecap="round">
      <path d="M 104 40 A 90 90 0 0 0 104 180" stroke="{t['line']}" stroke-width="10"/>
      <path d="M 196 40 A 90 90 0 0 1 196 180" stroke="{t['line']}" stroke-width="10"/>
      <path d="M 118 56 A 70 70 0 0 0 118 164" stroke="{t['teal']}" stroke-width="12"/>
      <path d="M 182 70 A 54 54 0 0 1 182 150" stroke="{t['indigo']}" stroke-width="12"/>
      <circle cx="150" cy="110" r="34" fill="{t['surface']}" stroke="{t['line']}" stroke-width="3"/>
      <g stroke="{t['ink']}" stroke-width="4" stroke-linejoin="round">
        <rect x="142" y="92" width="16" height="26" rx="8"/><path d="M 134 112 a 16 16 0 0 0 32 0 M 150 128 v 8"/></g>
      <text x="40" y="118" fill="{t['soft']}" font-family="Seed" font-size="18" stroke="none">L</text>
      <text x="252" y="118" fill="{t['soft']}" font-family="Seed" font-size="18" stroke="none">R</text></svg>"""
    return 1280, 320, f"""<div style="width:1280px;height:320px;display:flex;align-items:center;justify-content:space-between;padding:0 96px">
      <div>{wordmark(t, 64)}
        <div style="margin-top:26px;font-size:30px;font-weight:700">Keep the music in stereo. Use the microphone.</div>
        <div class="soft" style="margin-top:12px;font-size:21px">Open research on Bluetooth Classic audio</div></div>
      {arcs}</div>"""


def approach(t):
    def lane(y, color, label, sub, direction="right", dashed=False):
        x1, x2 = (150, 450) if direction == "right" else (450, 150)
        head = f"M {x2 - 14 if direction == 'right' else x2 + 14} {y - 10} L {x2} {y} L {x2 - 14 if direction == 'right' else x2 + 14} {y + 10}"
        dash = 'stroke-dasharray="3 12"' if dashed else ""
        return f"""<line x1="{x1}" y1="{y}" x2="{x2}" y2="{y}" stroke="{color}" stroke-width="6" stroke-linecap="round" {dash}/>
          <path d="{head}" fill="none" stroke="{color}" stroke-width="6" stroke-linecap="round" stroke-linejoin="round"/>
          <text x="300" y="{y - 18}" text-anchor="middle" font-family="Seed" font-weight="700" font-size="20" fill="{color}">{label}</text>
          <text x="300" y="{y + 34}" text-anchor="middle" font-family="Seed" font-size="16" fill="{t['soft']}">{sub}</text>"""

    def panel(title, note, lanes):
        return f"""<div style="flex:1;background:{t['surface']};border:2px solid {t['line']};border-radius:24px;padding:28px 30px 22px">
          <div style="font-size:26px;font-weight:700">{title}</div>
          <svg width="486" height="252" viewBox="40 0 520 270" xmlns="http://www.w3.org/2000/svg">
            <rect x="46" y="28" width="96" height="214" rx="18" fill="{t['bg']}" stroke="{t['line']}" stroke-width="2"/>
            <text x="94" y="142" text-anchor="middle" font-family="Seed" font-weight="700" font-size="19" fill="{t['ink']}">Phone</text>
            <rect x="458" y="28" width="96" height="214" rx="18" fill="{t['bg']}" stroke="{t['line']}" stroke-width="2"/>
            <text x="506" y="142" text-anchor="middle" font-family="Seed" font-weight="700" font-size="19" fill="{t['ink']}">Earbud</text>
            {lanes}</svg>
          <div class="soft" style="font-size:17px;margin-top:4px">{note}</div></div>"""

    conventional = panel("Conventional: mic on → HFP",
                         "Music switches to the call stream while the microphone is open.",
                         lane(80, t["amber"], "Music → mono call audio", "HFP · 8 or 16 kHz") +
                         lane(190, t["amber"], "Microphone", "SCO/eSCO synchronous link", "left"))
    duplex = panel("Overtooth Duplex",
                   "Same ACL link. No SCO/eSCO. An app with the SDK reads the microphone.",
                   lane(80, t["teal"], "Music stays stereo", "A2DP · SBC or AAC") +
                   lane(190, t["indigo"], "Microphone", "Opus frames over RFCOMM", "left"))
    return 1200, 460, f"""<div style="width:1200px;height:460px;padding:32px 40px;display:flex;gap:28px">{conventional}{duplex}</div>"""


def components(t):
    def card(color, soft, title, sub, status, detail):
        return f"""<div style="flex:1;background:{t['surface']};border:2px solid {t['line']};border-radius:22px;padding:26px 24px;display:flex;flex-direction:column">
          <div style="width:44px;height:6px;border-radius:3px;background:{color}"></div>
          <div style="font-size:24px;font-weight:700;margin-top:20px;white-space:nowrap">{title}</div>
          <div class="soft" style="font-size:16px;margin-top:8px;line-height:1.45;flex:1;min-height:94px">{sub}</div>
          <div style="align-self:flex-start;margin-top:18px;background:{soft};color:{color};font-weight:700;font-size:15px;padding:7px 14px;border-radius:99px;white-space:nowrap">{status}</div>
          <div class="soft" style="font-size:14px;margin-top:10px">{detail}</div></div>"""

    cards = "".join([
        card(t["teal"], t["tealSoft"], "Android SDK", "Overtooth Built-in. Connection, playout engine, fallback to the phone microphone.",
             "On a real phone", "1 phone · v0.2.0"),
        card(t["indigo"], t["indigoSoft"], "Showcase", "Reference app: stereo demo, echo and Wi-Fi calls, live link quality.",
             "Phone + emulator", "Single runs · ja / en"),
        card(t["teal"], t["tealSoft"], "Raspberry Pi 4", "Earbud reference: A2DP to wired speakers, USB microphone uplink.",
             "P4.4 passed · SBC", "AAC-LC on hold"),
        card(t["amber"], t["amberSoft"], "Firmware", "Portable C core, Duplex endpoint, ESP32-LyraT image.",
             "Built, not run on board", "Checked in software"),
    ])
    return 1200, 360, f"""<div style="width:1200px;height:360px;padding:32px 40px;display:flex;gap:20px">{cards}</div>"""


def social(t):
    chips = "".join(f"""<span style="border:2px solid {t['line']};border-radius:99px;padding:10px 20px;font-size:22px">{c}</span>"""
                    for c in ("Duplex protocol", "Android SDK", "Raspberry Pi reference"))
    return 1280, 640, f"""<div style="width:1280px;height:640px;padding:96px 104px;display:flex;flex-direction:column;justify-content:space-between">
      {wordmark(t, 92)}
      <div><div style="font-size:46px;font-weight:700;line-height:1.25">Keep the music in stereo.<br>Use the microphone.</div>
        <div class="soft" style="font-size:26px;margin-top:18px">Open research on Bluetooth Classic audio</div></div>
      <div style="display:flex;gap:14px">{chips}</div></div>"""


def wordmark_page(t):
    return 760, 200, f"""<div style="width:760px;height:200px;display:flex;align-items:center;padding:0 40px">{wordmark(t, 88)}</div>"""


def render(chrome, html, w, h, out, scale=2, final=None):
    with tempfile.TemporaryDirectory() as tmp:
        page = Path(tmp) / "page.html"
        page.write_text(html, encoding="utf-8")
        shot = Path(tmp) / "shot.png"
        subprocess.run([chrome, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files",
                        f"--force-device-scale-factor={scale}", f"--window-size={w},{h}", "--virtual-time-budget=3000",
                        f"--screenshot={shot}", page.as_uri()], check=True, capture_output=True)
        image = Image.open(shot).convert("RGB")
        if final:
            image = image.resize(final, Image.LANCZOS)
        image.save(out, optimize=True)
        print(out.relative_to(ROOT).as_posix(), image.size)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--chrome", default=shutil.which("chrome") or shutil.which("google-chrome")
                    or r"C:\Program Files\Google\Chrome\Application\chrome.exe")
    args = ap.parse_args()
    for name, t in THEMES.items():
        for kind, build in (("banner", banner), ("approach", approach), ("components", components), ("wordmark", wordmark_page)):
            w, h, body = build(t)
            html = f"<!doctype html><html><head><meta charset='utf-8'><style>{css(t)}</style></head><body>{body}</body></html>"
            render(args.chrome, html, w, h, OUT / f"{kind}-{name}.png")
    w, h, body = social(THEMES["dark"])
    html = f"<!doctype html><html><head><meta charset='utf-8'><style>{css(THEMES['dark'])}</style></head><body>{body}</body></html>"
    render(args.chrome, html, w, h, OUT / "social-preview.png", final=(1280, 640))


if __name__ == "__main__":
    main()
