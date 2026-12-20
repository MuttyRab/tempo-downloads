#!/usr/bin/env python3
"""Keep the software Android emulator and adb in the same sandbox namespace."""
import json,os,pathlib,subprocess,sys,time
root=pathlib.Path(__file__).resolve().parents[1]
sdk=root.parent/'toolchain/android-sdk'
env=os.environ.copy();env['ANDROID_I_WANT_MY_TCG']='yes';env['ANDROID_HOME']=str(sdk);env['ANDROID_AVD_HOME']='/home/agent/.config/.android/avd'
adb=str(sdk/'platform-tools/adb')
avd=sys.argv[1] if len(sys.argv)>1 else 'tempo-f21'
tag='device34' if '34' in avd else 'device'
log=open(root.parent/(tag+'-lab.log'),'w')
emulator_budget=set(sorted(os.sched_getaffinity(0))[:4])
emulator=subprocess.Popen([str(sdk/'emulator/emulator'),'-avd',avd,'-no-window','-no-audio','-no-boot-anim','-no-snapshot','-accel','off','-gpu','swiftshader_indirect','-memory','1536','-cores','2','-no-metrics','-show-kernel'],env=env,stdout=log,stderr=subprocess.STDOUT,preexec_fn=lambda:os.sched_setaffinity(0,emulator_budget))
subprocess.run([adb,'start-server'],env=env,capture_output=True)
print(json.dumps({'ready':True,'emulator_pid':emulator.pid}),flush=True)
fifo=root.parent/(tag+'-commands.fifo')
if fifo.exists():fifo.unlink()
os.mkfifo(fifo)
reader=os.fdopen(os.open(fifo,os.O_RDWR),'r')
for line in reader:
 try:
  request=json.loads(line)
  if request.get('exit'):break
  args=request.get('adb')
  if args is not None:
   if request.get('output'):
    with open(request['output'],'wb') as out:r=subprocess.run([adb]+args,env=env,stdout=out,stderr=subprocess.PIPE,timeout=request.get('timeout',30))
    print(json.dumps({'exit':r.returncode,'stderr':r.stderr.decode(errors='replace'),'output':request['output']}),flush=True)
   else:
    r=subprocess.run([adb]+args,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=request.get('timeout',30))
    print(json.dumps({'exit':r.returncode,'text':r.stdout.decode(errors='replace')[-20000:]}),flush=True)
  elif 'host' in request:
   r=subprocess.run(request['host'],env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=request.get('timeout',30),cwd=root)
   print(json.dumps({'exit':r.returncode,'text':r.stdout.decode(errors='replace')[-15000:]}),flush=True)
  else:print(json.dumps({'emulator_running':emulator.poll() is None,'emulator_exit':emulator.returncode}),flush=True)
 except Exception as e: print(json.dumps({'error':str(e)}),flush=True)
emulator.terminate()
try:emulator.wait(timeout=10)
except subprocess.TimeoutExpired:emulator.kill()
