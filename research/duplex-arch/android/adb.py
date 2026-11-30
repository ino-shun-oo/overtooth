"""adb with a hard timeout (adb hangs when its output is piped in this shell)."""
import subprocess, sys
try:
    r = subprocess.run([r"C:\platform-tools\adb.exe", *sys.argv[1:]], capture_output=True, timeout=40)
    sys.stdout.buffer.write(r.stdout[-6000:])
    sys.stdout.buffer.write(r.stderr[-2000:])
    print("\n[exit", r.returncode, "]")
except subprocess.TimeoutExpired:
    print("[adb timed out]")
