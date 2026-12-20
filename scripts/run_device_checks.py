#!/usr/bin/env python3
"""Run Tempo's native tests only on an explicitly identified emulator in this adb namespace."""
from pathlib import Path
import json,os,re,subprocess,sys,time
root=Path(__file__).resolve().parents[1];adb=str(root.parent/'toolchain/android-sdk/platform-tools/adb');out=root/'verification/v1.2.0';out.mkdir(parents=True,exist_ok=True)
serials=[line.split()[0] for line in subprocess.check_output([adb,'devices'],text=True).splitlines()[1:] if line.strip().endswith('device')]
if len(serials)!=1 or not serials[0].startswith('emulator-'):raise SystemExit('Tests require exactly one emulator; no physical-device app is modified')
def call(args,timeout=120):
 result=subprocess.run([adb,'-s',serials[0]]+args,text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=timeout);print(result.stdout,flush=True)
 if result.returncode:raise RuntimeError('adb command failed: '+args[0])
 return result.stdout
if call(['shell','getprop','sys.boot_completed']).strip()!='1':raise SystemExit('Wait for Android boot before tests')
for name in ['window_animation_scale','transition_animation_scale','animator_duration_scale']:call(['shell','settings','put','global',name,'0'])
call(['shell','settings','put','system','screen_off_timeout','1800000'])
call(['shell','settings','put','global','hide_error_dialogs','1'])
call(['shell','input','keyevent','KEYCODE_WAKEUP'])
call(['install','-r',str(root/'app/build/outputs/apk/debug/app-debug.apk')],180)
call(['install','-r',str(root/'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk')],180)
call(['logcat','-c'])
classes='app.tempo.podcasts.PriorityUiDeviceTest,app.tempo.podcasts.BackgroundDeviceTest,app.tempo.podcasts.PlaybackDeviceTest,app.tempo.podcasts.ResilienceDeviceTest,app.tempo.podcasts.RenderedScreensDeviceTest'
started=time.time();result=subprocess.run([adb,'-s',serials[0],'shell','am','instrument','-w','-e','class',classes,'app.tempo.podcasts.test/androidx.test.runner.AndroidJUnitRunner'],text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=1200)
(out/'native-tests.txt').write_text(result.stdout);print(result.stdout,flush=True)
log=call(['logcat','-d','-v','threadtime','-s','System.out','TestRunner','AndroidRuntime','ExoPlayerImplInternal']);(out/'native-events.txt').write_text(log)
subprocess.run([adb,'-s',serials[0],'pull','/sdcard/Android/data/app.tempo.podcasts/files/verification',str(out/'native-screens')],stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
passed=result.returncode==0 and re.search(r'OK \(\d+ tests?\)',result.stdout) is not None
(out/'native-result.json').write_text(json.dumps({'passed':passed,'duration_seconds':round(time.time()-started,1),'emulator':serials[0],'instrumentation_returncode':result.returncode},indent=2))
raise SystemExit(0 if passed else 1)
