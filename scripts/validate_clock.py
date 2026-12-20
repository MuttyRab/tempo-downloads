#!/usr/bin/env python3
"""Offline playback clock control, serialized after release validation; test devices only."""
from pathlib import Path
import json,os,re,subprocess,time,hashlib
root=Path(__file__).resolve().parents[1];sdk=root.parent/'toolchain/android-sdk';out=root/'verification/v1.2.2/native-clock-control';out.mkdir(parents=True,exist_ok=True)
env=os.environ.copy();registry=root.parent/'clock-avd-registry';registry.mkdir(exist_ok=True)
(registry/'tempo-clock.ini').write_text('avd.ini.encoding=UTF-8\npath='+str(root.parent/'toolchain/avds/tempo-f21-api34.avd')+'\ntarget=android-34\n')
env.update(ANDROID_HOME=str(sdk),ANDROID_AVD_HOME=str(registry),ANDROID_I_WANT_MY_TCG='yes')
adbpath=str(sdk/'platform-tools/adb');serial='emulator-5582';budget=set(sorted(os.sched_getaffinity(0))[:4]);report={'complete':False,'physical_device':False,'purpose':'Screen-on control for the original unchanged45s timing failure','errors':[]}
def log(value):print(time.strftime('%H:%M:%S')+' '+value,flush=True)
def adb(args,timeout=90,check=True):
 result=subprocess.run([adbpath,'-s',serial,*args],env=env,text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=timeout)
 if check and result.returncode:raise RuntimeError('adb '+args[0]+': '+result.stdout[-1500:])
 return result
emulog=(out/'emulator.log').open('w');emulator=subprocess.Popen([str(sdk/'emulator/emulator'),'-avd','tempo-clock','-port','5582','-no-window','-no-audio','-no-snapshot','-no-boot-anim','-accel','off','-gpu','off','-feature','-Vulkan','-memory','1024','-cores','2','-no-metrics'],env=env,stdout=emulog,stderr=subprocess.STDOUT,preexec_fn=lambda:os.sched_setaffinity(0,budget))
try:
 subprocess.run([adbpath,'start-server'],env=env,capture_output=True,timeout=30);start=time.monotonic();last=start;log('Booting the clock-control device; no Gradle or release validation runs concurrently')
 while time.monotonic()-start<600:
  if emulator.poll() is not None:raise RuntimeError('Emulator exited: '+str(emulator.returncode))
  try:
   if adb(['shell','getprop','sys.boot_completed'],12,False).stdout.strip()=='1':break
  except subprocess.TimeoutExpired:pass
  if time.monotonic()-last>45:log('Booting ('+str(round(time.monotonic()-start))+'s)');last=time.monotonic()
  time.sleep(3)
 else:raise RuntimeError('Boot timeout')
 assert adb(['shell','getprop','ro.kernel.qemu']).stdout.strip()=='1';report['sdk']=adb(['shell','getprop','ro.build.version.sdk']).stdout.strip();report['boot_seconds']=round(time.monotonic()-start,1)
 for key in ['window_animation_scale','transition_animation_scale','animator_duration_scale']:adb(['shell','settings','put','global',key,'0'])
 adb(['shell','settings','put','global','hide_error_dialogs','1']);adb(['shell','settings','put','system','screen_off_timeout','1800000']);adb(['shell','input','keyevent','KEYCODE_WAKEUP'])
 adb(['uninstall','app.tempo.podcasts.test'],check=False);adb(['uninstall','app.tempo.podcasts'],check=False)
 adb(['install',str(root/'app/build/outputs/apk/debug/app-debug.apk')],180);adb(['install',str(root/'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk')],180);adb(['logcat','-c']);log('Measuring45s screen-on and45s screen-off; no publisher/network needed')
 started=time.monotonic();result=adb(['shell','am','instrument','-w','-e','class','app.tempo.podcasts.PlaybackClockDeviceTest','app.tempo.podcasts.test/androidx.test.runner.AndroidJUnitRunner'],420,False);(out/'PlaybackClockDeviceTest.txt').write_text(result.stdout);log(result.stdout[-3000:]);report['functional_check_passed']=result.returncode==0 and 'OK (1 test)' in result.stdout;report['elapsed_seconds']=round(time.monotonic()-started,1)
 data=adb(['exec-out','run-as','app.tempo.podcasts','cat','files/playback-clock-diagnostic.json'],30,False)
 if data.returncode==0:
  (out/'clock.json').write_text(data.stdout);clock=json.loads(data.stdout)
  for name in ['screen_on','screen_off']:
   if name in clock:
    phase=clock[name];report[name]={'elapsed_ms':phase['elapsed_ms'],'advance_ms':phase['advance_ms'],'advance_35s_met':phase['advance_ms']>35000,'after':phase['after']}
 report['complete']=report.get('functional_check_passed',False) and 'screen_off' in report
 (out/'native-events.txt').write_text(adb(['logcat','-d','-v','threadtime','-s','System.out','TestRunner','AndroidRuntime','ExoPlayerImplInternal'],60,False).stdout)
except Exception as error:report['errors'].append(str(error));log('Clock validation stopped: '+str(error))
finally:
 (out/'result.json').write_text(json.dumps(report,indent=2));emulator.terminate()
 try:emulator.wait(timeout=12)
 except subprocess.TimeoutExpired:emulator.kill()
 emulog.close()
log(json.dumps(report))
