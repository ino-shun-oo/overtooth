r"""Decode the SDP service records Windows has cached for a paired Bluetooth device.

Read-only: it reads HKLM\SYSTEM\CurrentControlSet\Services\BTHPORT\Parameters\Devices\<address>
(readable without administrator rights) and prints each record, plus the controller identity
(manufacturer, LMP version) and the extended inquiry response block.

Usage: python sdp_decode.py 0123456789ab        (address as 12 hex digits, no separators)
"""
import sys, winreg

UUIDS = {"1101": "SerialPort", "1108": "Headset", "110A": "AudioSource", "110B": "AudioSink", "110C": "AVRCP-Target",
         "110D": "A2DP", "110E": "AVRCP", "110F": "AVRCP-Controller", "111E": "Handsfree", "111F": "HandsfreeAG",
         "113B": "MultiProfile", "1200": "PnP", "1203": "GenericAudio", "0100": "L2CAP", "0003": "RFCOMM",
         "0019": "AVDTP", "0017": "AVCTP", "0001": "SDP", "1002": "PublicBrowse"}
ATTRS = {0: "handle", 1: "serviceClass", 4: "protocol", 5: "browse", 6: "lang", 9: "profile", 0x100: "name",
         0x102: "provider", 0x200: "attr200", 0x201: "attr201", 0x202: "attr202", 0x311: "SupportedFeatures"}


def parse(b, i=0):
    h = b[i]; t, s = h >> 3, h & 7; i += 1
    if t == 0:
        return None, i
    if s < 5:
        n = [1, 2, 4, 8, 16][s]
    else:
        ln = {5: 1, 6: 2, 7: 4}[s]; n = int.from_bytes(b[i:i + ln], "big"); i += ln
    d = b[i:i + n]; i += n
    if t == 1: return ("u", int.from_bytes(d, "big")), i
    if t == 2: return ("s", int.from_bytes(d, "big", signed=True)), i
    if t == 3:
        if n <= 4: return ("uuid", ("%04X" if n == 2 else "%08X") % int.from_bytes(d, "big")), i
        x = d.hex(); return ("uuid", f"{x[:8]}-{x[8:12]}-{x[12:16]}-{x[16:20]}-{x[20:]}"), i
    if t == 4: return ("str", d.decode("utf-8", "replace")), i
    if t == 5: return ("bool", d[0] != 0), i
    if t in (6, 7):
        out, j = [], 0
        while j < len(d):
            v, j = parse(d, j); out.append(v)
        return ("seq", out), i
    return ("raw", d.hex()), i


def fmt(v):
    if v is None: return "nil"
    k, x = v
    if k == "seq": return "[" + ", ".join(fmt(e) for e in x) + "]"
    if k == "uuid": return UUIDS.get(x, x)
    if k == "u": return f"0x{x:X}"
    return repr(x)


def main():
    addr = sys.argv[1].lower().replace(":", "")
    base = rf"SYSTEM\CurrentControlSet\Services\BTHPORT\Parameters\Devices\{addr}".replace("\\\\", "\\")
    with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, base) as k:
        for name in ("ManufacturerId", "LmpVersion", "LmpSubversion"):
            print(f"{name}: {winreg.QueryValueEx(k, name)[0]}")
        eir = winreg.QueryValueEx(k, "EirData")[0]; i = 0
        while i < len(eir) and eir[i]:
            n, t = eir[i], eir[i + 1]; print(f"EIR type 0x{t:02X}: {bytes(eir[i + 2:i + 1 + n]).hex()}"); i += 1 + n
    with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, base + r"\CachedServices".replace("\\\\", "\\")) as k:
        j = 0
        while True:
            try: name, val, _ = winreg.EnumValue(k, j)
            except OSError: break
            j += 1
            rec, _ = parse(bytes(val))
            print("---", name)
            for a, v in zip(rec[1][0::2], rec[1][1::2]):
                print(f"   {ATTRS.get(a[1], hex(a[1])):18s} {fmt(v)}")


if __name__ == "__main__":
    main()
