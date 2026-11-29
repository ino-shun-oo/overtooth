"""How long does the controller keep answering after it is plugged in?

Waits for the adapter to appear, then sends a harmless read-only command once a second for a while,
keeping the USB handle open the whole time, and prints when answers start and stop.

Usage: python alive_monitor.py [seconds]
"""
import sys, time

import usb1
import bumble.transport.usb  # noqa: F401  (loads the bundled libusb)

VID, PID = 0x0BDA, 0xC820
READ_LOCAL_VERSION = bytes([0x01, 0x10, 0x00])


def main(seconds):
    ctx = usb1.USBContext()
    ctx.open()
    print("waiting for the adapter (unplug and replug it now)...", flush=True)
    gone = False
    t_wait = time.time()
    while True:
        dev = next((d for d in ctx.getDeviceIterator(skip_on_error=True) if d.getVendorID() == VID and d.getProductID() == PID), None)
        if dev is None:
            gone = True
        elif gone:
            break
        if time.time() - t_wait > 300:
            print("RESULT: adapter was never replugged")
            return
        time.sleep(0.3)
    t0 = time.time()
    print("adapter appeared", flush=True)
    h = None
    for _ in range(40):                         # the WinUSB function takes a moment to become openable
        try:
            h = dev.open()
            h.claimInterface(0)
            break
        except Exception:
            time.sleep(0.25)
            dev = next((d for d in ctx.getDeviceIterator(skip_on_error=True) if d.getVendorID() == VID and d.getProductID() == PID), dev)
    if h is None:
        print("RESULT: could not open the adapter")
        return
    print(f"opened {time.time() - t0:.1f} s after it appeared", flush=True)
    last = None
    while time.time() - t0 < seconds:
        t = time.time() - t0
        try:
            h.controlWrite(0x20, 0, 0, 0, READ_LOCAL_VERSION, timeout=800)
            try:
                ev = bytes(h.interruptRead(0x81, 255, timeout=800))
                state = "answers"
            except Exception:
                state = "accepts, no event"
        except Exception as e:
            state = "silent (" + type(e).__name__ + ")"
        if state != last:
            print(f"{t:6.1f} s: {state}", flush=True)
            last = state
        time.sleep(max(0, 1.0 - (time.time() - t0 - t)))
    print(f"RESULT: final state after {seconds:.0f} s = {last}", flush=True)


if __name__ == "__main__":
    main(float(sys.argv[1]) if len(sys.argv) > 1 else 90)
