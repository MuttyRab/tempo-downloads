#!/usr/bin/env python3
"""Wait for the software emulator's first boot, then run native checks in the same namespace."""
from pathlib import Path
import subprocess,time
root=Path(__file__).resolve().parents[1];adb=str(root.parent/'toolchain/android-sdk/platform-tools/adb');deadline=time.monotonic()+600
while time.monotonic()<deadline:
 try:
  result=subprocess.run([adb,'shell','getprop','sys.boot_completed'],stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,timeout=15)
  if result.stdout.strip()=='1':break
 except subprocess.TimeoutExpired:pass
 time.sleep(5)
else:raise SystemExit('Android boot did not complete within10minutes')
raise SystemExit(subprocess.call(['python3','-u',str(root/'scripts/run_device_checks.py')]))
