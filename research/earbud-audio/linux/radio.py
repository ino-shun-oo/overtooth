"""Count Bluetooth HCI events locally, without saving packet contents."""

from collections import Counter
import json
import re
import subprocess
import sys

EVENTS = {
    "acl_connect": re.compile(r"> HCI Event: (?:Connect|Connection) Complete "),
    "sync_request": re.compile(r"< HCI Command: .*Synchronous Connection"),
    "sync_complete": re.compile(r"> HCI Event: (?:Synchronous Connect(?:ion)? Complete|Synchronous Connect(?:ion)? Changed)"),
    "classic_sco_command": re.compile(r"< HCI Command: Add SCO Connection"),
    "sco_data": re.compile(r"(?:<|>) SCO Data"),
    "encryption_change": re.compile(r"> HCI Event: Encryption Change"),
    "acl_data": re.compile(r"(?:<|>) ACL Data"),
}


def count(lines):
    result = Counter()
    for line in lines:
        for name, pattern in EVENTS.items():
            if pattern.search(line):
                result[name] += 1
    return {name: result[name] for name in EVENTS}


def main():
    seconds = int(sys.argv[1])
    if seconds <= 0:
        raise SystemExit("Expected a positive duration.")
    proc = subprocess.Popen(
        ["sudo", "timeout", "--signal=INT", str(seconds), "stdbuf", "-oL", "btmon"],
        stdout=subprocess.PIPE, text=True, errors="replace",
    )
    received = count(proc.stdout)
    if proc.wait() not in (0, 124, 130):
        raise SystemExit("The HCI monitor did not complete.")
    print(json.dumps({"window_seconds": seconds, "hci_counts_all_adapters": received,
                      "observed_acl_data": received["acl_data"] > 0}, indent=2))


if __name__ == "__main__":
    main()
