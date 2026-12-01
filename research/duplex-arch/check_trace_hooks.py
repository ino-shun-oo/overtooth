"""Check, without any radio, that the timing recorder of pc_earbud.py really sees the controller's events.

    python check_trace_hooks.py

pc_earbud.py wraps two methods of Bumble's Host to time-stamp "packets completed" and "mode change" events. A wrong
method or field name would not crash anything: it would leave the trace empty after an hour of measuring. This runs
the two-device simulation (sim_duplex.py, Bumble's LocalLink) with the same wrapper installed on every host and
reports how many events were recorded and how many could not be.

Simulation: it shows that the hook and the field names are right for this Bumble version. It says nothing about how
a real controller times these events.
"""
import asyncio, time

import bumble.device

import sim_duplex

trace = {"completed": [], "mode": [], "record_errors": 0, "last_record_error": None}
t0 = time.perf_counter()


def wrap(host, name, record):
    original = getattr(host, name, None)
    if original is None:
        trace["record_errors"] += 1
        trace["last_record_error"] = f"Host has no {name}"
        return

    def wrapped(event, *a, **kw):
        try:
            record(event)
        except Exception as error:
            trace["record_errors"] += 1
            trace["last_record_error"] = repr(error)[:200]
        return original(event, *a, **kw)
    setattr(host, name, wrapped)


def install(device):
    # the same two records as pc_earbud.py
    wrap(device.host, "on_hci_number_of_completed_packets_event",
         lambda e: trace["completed"].append((round(time.perf_counter() - t0, 4), int(sum(e.num_completed_packets)))))
    wrap(device.host, "on_hci_mode_change_event",
         lambda e: trace["mode"].append((round(time.perf_counter() - t0, 3), int(e.current_mode), int(e.interval))))
    return device


original_with_hci = bumble.device.Device.with_hci


def with_hci(*args, **kwargs):
    return install(original_with_hci(*args, **kwargs))


bumble.device.Device.with_hci = with_hci

if __name__ == "__main__":
    result = asyncio.run(sim_duplex.run("rfcomm", 2, (0.0, 0), 10, 24000, 4.0, quiet=True))
    done = sum(n for _, n in trace["completed"])
    print(f"completed-packets events recorded: {len(trace['completed'])} (covering {done} packets)")
    print(f"mode-change events recorded: {len(trace['mode'])} (the simulated controller may never change mode)")
    print(f"recorder errors: {trace['record_errors']} {trace['last_record_error'] or ''}")
    ok = len(trace["completed"]) > 50 and trace["record_errors"] == 0
    print("OK: the completed-packets hook and its field names work" if ok else "FAILED: the trace would be empty or wrong")
    raise SystemExit(0 if ok else 1)
