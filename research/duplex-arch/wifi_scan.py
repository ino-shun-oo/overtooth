"""Ask Windows to scan for Wi-Fi networks at known moments, to see whether a scan stalls Bluetooth.

The PC's Bluetooth adapter is a combo chip: Wi-Fi and Bluetooth share one radio. If a Wi-Fi scan
takes the radio away, the music stream from the phone should show a gap at that moment.
Run it while pc_earbud.py is receiving music and compare the printed times with its "music gap" lines.

    python wifi_scan.py --every 20 --count 6

Only asks for a scan (what the Wi-Fi settings page does). Connects to nothing, changes no setting.
"""
import argparse, ctypes, time
from ctypes import wintypes


class GUID(ctypes.Structure):
    _fields_ = [("a", wintypes.DWORD), ("b", wintypes.WORD), ("c", wintypes.WORD), ("d", ctypes.c_ubyte * 8)]


class INFO(ctypes.Structure):
    _fields_ = [("guid", GUID), ("description", wintypes.WCHAR * 256), ("state", wintypes.DWORD)]


class LIST(ctypes.Structure):
    _fields_ = [("count", wintypes.DWORD), ("index", wintypes.DWORD), ("info", INFO * 8)]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--every", type=float, default=20)
    ap.add_argument("--count", type=int, default=6)
    ap.add_argument("--match", default="8821", help="scan only adapters whose description contains this")
    args = ap.parse_args()
    api = ctypes.windll.wlanapi
    handle, version = wintypes.HANDLE(), wintypes.DWORD()
    assert api.WlanOpenHandle(2, None, ctypes.byref(version), ctypes.byref(handle)) == 0
    plist = ctypes.POINTER(LIST)()
    assert api.WlanEnumInterfaces(handle, None, ctypes.byref(plist)) == 0
    adapters = [plist.contents.info[i] for i in range(plist.contents.count) if args.match in plist.contents.info[i].description]
    print("adapters:", [a.description for a in adapters], flush=True)
    for k in range(args.count):
        time.sleep(args.every)
        for a in adapters:
            code = api.WlanScan(handle, ctypes.byref(a.guid), None, None, None)
            print(f"{time.strftime('%H:%M:%S')} scan requested (result {code})", flush=True)


if __name__ == "__main__":
    main()
