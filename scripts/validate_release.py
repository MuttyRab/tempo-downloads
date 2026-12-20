#!/usr/bin/env python3
"""Run native checks and signed upgrades on a disposable, explicitly verified emulator."""
from pathlib import Path
import json, os, re, subprocess, sys, time

root = Path(__file__).resolve().parents[1]
sdk = root.parent / 'toolchain/android-sdk'
search_only = '--search-only' in sys.argv
search_upgrade = '--search-upgrade' in sys.argv
metadata = json.loads((root/'app/build/outputs/apk/release/output-metadata.json').read_text())['elements'][0]
version = metadata['versionName']
version_code = metadata['versionCode']
out = root / ('verification/v'+version) / ('native-search' if search_only else 'native-search-upgrade' if search_upgrade else 'native')
out.mkdir(parents=True, exist_ok=True)
env = os.environ.copy()
registry = root.parent/'toolchain/avd-registry'
registry.mkdir(exist_ok=True)
(registry/'tempo-f21-api34.ini').write_text('avd.ini.encoding=UTF-8\npath='+
    str(root.parent/'toolchain/avds/tempo-f21-api34.avd')+'\ntarget=android-34\n')
env.update(ANDROID_HOME=str(sdk), ANDROID_AVD_HOME=str(registry),
           ANDROID_I_WANT_MY_TCG='yes')
adb_path = str(sdk/'platform-tools/adb')
serial = 'emulator-5580'
report = {'complete': False, 'groups': [], 'errors': [], 'physical_dumberos_device': False}

def log(value):
    print(time.strftime('%H:%M:%S')+' '+value, flush=True)

def adb(args, timeout=90, check=True):
    result = subprocess.run([adb_path, '-s', serial, *args], env=env, text=True,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)
    if check and result.returncode:
        raise RuntimeError('adb '+args[0]+': '+result.stdout[-1500:])
    return result

def save():
    (out/'result.json').write_text(json.dumps(report, indent=2))

emulator_log = (out/'emulator.log').open('w')
budget = set(sorted(os.sched_getaffinity(0))[:4])
emulator = subprocess.Popen([
    str(sdk/'emulator/emulator'), '-avd', 'tempo-f21-api34', '-port', '5580',
    '-no-window', '-no-audio', '-no-snapshot', '-no-boot-anim', '-accel', 'off',
    '-gpu', 'off', '-feature', '-Vulkan', '-memory', '1024', '-cores', '2',
    '-no-metrics', '-show-kernel'], env=env, stdout=emulator_log, stderr=subprocess.STDOUT,
    preexec_fn=lambda: os.sched_setaffinity(0, budget))
try:
    subprocess.run([adb_path, 'start-server'], env=env, capture_output=True, timeout=30)
    log('Starting stable Android 14 test device; no Gradle build is running')
    started = time.monotonic()
    last = started
    while time.monotonic()-started < 600:
        if emulator.poll() is not None:
            raise RuntimeError('Emulator exited during boot: '+str(emulator.returncode))
        try:
            boot = adb(['shell', 'getprop', 'sys.boot_completed'], timeout=12, check=False)
            if boot.stdout.strip() == '1':
                break
        except subprocess.TimeoutExpired:
            pass
        if time.monotonic()-last > 40:
            log('Android is booting ('+str(round(time.monotonic()-started))+'s)')
            last = time.monotonic()
        time.sleep(3)
    else:
        raise RuntimeError('Android boot did not complete')
    assert serial.startswith('emulator-')
    assert adb(['shell', 'getprop', 'ro.kernel.qemu']).stdout.strip() == '1'
    report['sdk'] = adb(['shell', 'getprop', 'ro.build.version.sdk']).stdout.strip()
    report['boot_seconds'] = round(time.monotonic()-started, 1)
    log('Android booted; preparing test keyboard and native app')
    for setting in ('window_animation_scale','transition_animation_scale','animator_duration_scale'):
        adb(['shell', 'settings', 'put', 'global', setting, '0'])
    adb(['shell', 'settings', 'put', 'global', 'hide_error_dialogs', '1'])
    adb(['shell', 'settings', 'put', 'system', 'screen_off_timeout', '1800000'])
    adb(['shell', 'settings', 'put', 'secure', 'show_ime_with_hard_keyboard', '1'])
    adb(['shell', 'input', 'keyevent', 'KEYCODE_WAKEUP'])
    keyboard = root.parent/'toolchain/downloads/tt9-v64.0.apk'
    if keyboard.exists():
        adb(['install', '-r', str(keyboard)], timeout=180)
    methods = adb(['shell', 'ime', 'list', '-a', '-s']).stdout
    (out/'input-methods.txt').write_text(methods)
    candidates = [line.strip() for line in methods.splitlines() if '/' in line]
    selected = next((line for line in candidates if 'tt9' in line.lower()), None)
    if selected:
        adb(['shell', 'ime', 'enable', selected])
        adb(['shell', 'ime', 'set', selected])
    report['input_method'] = selected
    adb(['uninstall', 'app.tempo.podcasts.test'], check=False)
    adb(['uninstall', 'app.tempo.podcasts'], check=False)
    adb(['install', str(root/'app/build/outputs/apk/debug/app-debug.apk')], timeout=180)
    adb(['install', str(root/'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk')], timeout=180)
    adb(['logcat', '-c'])
    groups = [('SearchInputDeviceTest',2,240), ('PriorityUiDeviceTest',2,240),
              ('PlaybackDeviceTest',3,360), ('ResilienceDeviceTest',3,420),
              ('BackgroundDeviceTest',2,420), ('RenderedScreensDeviceTest',1,240)]
    if search_only or search_upgrade:
        groups = groups[:1]
    for name, expected, timeout in groups:
        if emulator.poll() is not None:
            raise RuntimeError('Emulator exited before '+name)
        adb(['shell', 'am', 'force-stop', 'app.tempo.podcasts'])
        adb(['shell', 'input', 'keyevent', 'KEYCODE_WAKEUP'])
        log('Running '+name)
        started = time.monotonic()
        try:
            result = adb(['shell', 'am', 'instrument', '-w', '-e', 'class',
                          'app.tempo.podcasts.'+name,
                          'app.tempo.podcasts.test/androidx.test.runner.AndroidJUnitRunner'],
                         timeout=timeout, check=False)
            text = result.stdout
            match = re.search(r'OK \((\d+) tests?\)', text)
            passed = result.returncode == 0 and match is not None and int(match[1]) == expected
        except subprocess.TimeoutExpired as error:
            text = str(error.stdout or '')+'\nInstrumentation timeout'
            match = None
            passed = False
        (out/(name+'.txt')).write_text(text)
        report['groups'].append({'class':name,'passed':passed,
            'tests':int(match[1]) if match else 0,'seconds':round(time.monotonic()-started,1)})
        save()
        log(name+(' PASSED' if passed else ' FAILED')+'\n'+text[-2200:])
    (out/'native-events.txt').write_text(adb(['logcat','-d','-v','threadtime','-s',
        'System.out','TestRunner','AndroidRuntime','ExoPlayerImplInternal'],timeout=60).stdout)
    # ATD screenshots are intentionally not presented as rendering evidence.
    if not search_only:
        log('Verifying the exact signed APK over the previous signed versions')
        adb(['uninstall','app.tempo.podcasts.test'])
        adb(['uninstall','app.tempo.podcasts'])
        first = None
        upgrades = [(root.parent/'recovery/Tempo-1.1.1.apk',4),
                    (root.parent/'recovery/Tempo-1.2.0.apk',5),
                    (root/'app/build/outputs/apk/release/app-release.apk',version_code)]
        if search_upgrade:
            upgrades = [(root.parent/'deliverables/Tempo-1.2.1.apk',6),upgrades[-1]]
        for apk, code in upgrades:
            result = adb(['install', *(['-r'] if first else []), str(apk)],timeout=180)
            package = adb(['shell','dumpsys','package','app.tempo.podcasts']).stdout
            (out/('signed-version-'+str(code)+'.txt')).write_text(result.stdout+package)
            installed = re.search(r'firstInstallTime=(.+)',package).group(1).strip()
            if first is None:
                first = installed
            assert first == installed
            assert 'versionCode='+str(code) in package
            adb(['logcat','-c'])
            launch = adb(['shell','am','start','-W','-n','app.tempo.podcasts/.MainActivity'],timeout=120).stdout
            (out/('launch-version-'+str(code)+'.txt')).write_text(launch)
            assert 'Status: ok' in launch
            time.sleep(3)
            runtime = adb(['logcat','-d','-v','threadtime','-s','AndroidRuntime']).stdout
            (out/('runtime-version-'+str(code)+'.txt')).write_text(runtime)
            assert 'FATAL EXCEPTION' not in runtime
            assert adb(['shell','pidof','app.tempo.podcasts']).stdout.strip()
            adb(['shell','am','force-stop','app.tempo.podcasts'])
        report['signed_upgrade_and_launch'] = True
    report['complete'] = all(group['passed'] for group in report['groups'])
    log('Requested native groups passed='+str(report['complete']))
except Exception as error:
    report['errors'].append(str(error))
    log('Validation stopped: '+str(error))
finally:
    save()
    emulator.terminate()
    try:
        emulator.wait(timeout=12)
    except subprocess.TimeoutExpired:
        emulator.kill()
    emulator_log.close()
sys.exit(0 if report['complete'] else 1)
