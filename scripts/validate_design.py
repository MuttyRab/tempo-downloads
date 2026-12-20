#!/usr/bin/env python3
"""Validate shared gradients, larger tabs, clean player times, native 128 kbps playback and signed update."""
from pathlib import Path
import argparse, json, os, re, subprocess, time

parser = argparse.ArgumentParser()
parser.add_argument('--api', type=int, choices=(30, 34), required=True)
parser.add_argument('--archive-release', action='store_true')
parser.add_argument('--install-only', action='store_true')
parser.add_argument('--previous-apk', type=Path)
parser.add_argument('--previous-code', type=int)
parser.add_argument('--emulator-cores', type=int, default=2, choices=(2, 4))
parser.add_argument('--emulator-memory', type=int, choices=(1536, 3072, 4096))
args = parser.parse_args()
if (args.previous_apk is None) != (args.previous_code is None):
    parser.error('--previous-apk and --previous-code must be used together')
root = Path(__file__).resolve().parents[1]
sdk = root.parent / 'toolchain/android-sdk'
name = 'tempo-f21-api' + str(args.api)
release_dir = root / 'app/build/outputs/apk/release'
release = json.loads((release_dir / 'output-metadata.json').read_text())['elements'][0]
out = root / 'verification' / ('v' + release['versionName']) / ('native-api' + str(args.api) + ('-install' if args.install_only else ''))
out.mkdir(parents=True, exist_ok=True)
registry = root.parent / 'toolchain/avd-registry'
registry.mkdir(exist_ok=True)
(registry / (name + '.ini')).write_text('avd.ini.encoding=UTF-8\npath=' +
    str(root.parent / ('toolchain/avds/' + name + '.avd')) + '\ntarget=android-' + str(args.api) + '\n')
env = os.environ.copy()
env.update(ANDROID_HOME=str(sdk), ANDROID_AVD_HOME=str(registry), ANDROID_I_WANT_MY_TCG='yes')
serial = 'emulator-5582'
report = {'api': args.api, 'complete': False, 'groups': [], 'errors': [], 'physical_device': False}

def log(message):
    print(time.strftime('%H:%M:%S') + ' ' + message, flush=True)

def adb(arguments, timeout=90, check=True):
    result = subprocess.run([str(sdk / 'platform-tools/adb'), '-s', serial, *arguments],
        env=env, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout)
    if check and result.returncode:
        raise RuntimeError(result.stdout[-2000:])
    return result.stdout

def save():
    (out / 'result.json').write_text(json.dumps(report, indent=2))

def await_package_service():
    deadline = time.monotonic() + 90
    ready = 0
    while time.monotonic() < deadline:
        try:
            result = adb(['shell', 'cmd', 'package', 'path', 'android'], timeout=12, check=False)
        except subprocess.TimeoutExpired:
            result = ''
        ready = ready + 1 if result.strip().startswith('package:') else 0
        if ready >= 2:
            return
        time.sleep(3)
    raise RuntimeError('Android package service did not become stable after boot')

def check_signed_upgrade():
    await_package_service()
    # This disposable emulator has no internet-backed package verifier.
    adb(['shell', 'settings', 'put', 'global', 'verifier_verify_adb_installs', '0'])
    adb(['shell', 'settings', 'put', 'global', 'package_verifier_enable', '0'])
    report['emulator_adb_package_verifier_disabled'] = True
    previous = ((root.parent / 'deliverables/Tempo-1.3.0.apk', 8) if args.archive_release
                else (root.parent / 'responsive-recovery/Tempo-1.2.2.apk', 7))
    if args.previous_apk is not None:
        previous = (args.previous_apk.resolve(), args.previous_code)
    log('Installing signed release over versionCode ' + str(previous[1]))
    adb(['uninstall', 'app.tempo.podcasts.test'], check=False)
    adb(['uninstall', 'app.tempo.podcasts'], check=False)
    first = None
    for apk, code in [previous, (release_dir / release['outputFile'], release['versionCode'])]:
        log('Installing versionCode ' + str(code))
        evidence = out / ('signed-' + str(code) + '.txt')
        install = adb(['install', '--no-incremental', *(['-r'] if first else []), str(apk)], timeout=180)
        evidence.write_text(install)
        assert 'Success' in install, install
        package = adb(['shell', 'dumpsys', 'package', 'app.tempo.podcasts'])
        evidence.write_text(install + package)
        stamp = re.search(r'firstInstallTime=(.+)', package)
        assert stamp is not None, 'Package manager did not report firstInstallTime'
        if first is None: first = stamp.group(1).strip()
        assert stamp.group(1).strip() == first, 'Update changed the first install timestamp'
        assert re.search(r'\bversionCode=' + str(code) + r'\b', package), 'Unexpected installed version'
        if args.archive_release and code == previous[1]:
            continue
        adb(['logcat', '-c'])
        log('Launching versionCode ' + str(code))
        try:
            launch = adb(['shell', 'am', 'start', '-W', '-n',
                'app.tempo.podcasts/.MainActivity'], timeout=120, check=False)
        except subprocess.TimeoutExpired as error:
            launch = str(error.stdout or '') + '\nLaunch wait timed out'
        evidence.write_text(install + launch + package)
        time.sleep(3)
        runtime = adb(['logcat', '-d', '-s', 'AndroidRuntime'])
        (out / ('runtime-' + str(code) + '.txt')).write_text(runtime)
        assert 'FATAL EXCEPTION' not in runtime, runtime[-1200:]
        if 'Status: ok' not in launch:
            activities = adb(['shell', 'dumpsys', 'activity', 'activities'])
            (out / ('activities-' + str(code) + '.txt')).write_text(activities)
            assert any('ResumedActivity' in line and 'app.tempo.podcasts/.MainActivity' in line
                       for line in activities.splitlines()), launch[-1200:]
        assert adb(['shell', 'pidof', 'app.tempo.podcasts'], check=False).strip().isdigit(), (
            'Tempo process was absent after launch')
        adb(['shell', 'am', 'force-stop', 'app.tempo.podcasts'])
    report['signed_upgrade'] = True
    save()

subprocess.run([str(sdk / 'platform-tools/adb'), 'start-server'],
    env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30, check=True)
emulator_log = (out / 'emulator.log').open('w')
available = sorted(os.sched_getaffinity(0))
if args.emulator_cores > 2:
    budget = set(available[:args.emulator_cores + 2])
else:
    budget = set(available[:4] if args.api == 30 or args.install_only or len(available) < 8 else available[4:8])
memory = args.emulator_memory or (1024 if args.install_only else 1536)
emulator = subprocess.Popen([str(sdk / 'emulator/emulator'), '-avd', name, '-port', '5582',
    '-read-only',
    '-no-window', '-no-audio', '-no-snapshot', '-no-boot-anim', '-accel', 'off',
    '-gpu', 'swiftshader_indirect' if args.api == 30 else 'off', '-feature', '-Vulkan',
    '-memory', str(memory), '-cores', str(args.emulator_cores), '-no-metrics'], env=env,
    stdout=emulator_log, stderr=subprocess.STDOUT,
    preexec_fn=lambda: os.sched_setaffinity(0, budget))
try:
    log('Booting Android ' + ('11' if args.api == 30 else '14') + '; Gradle is stopped')
    started = time.monotonic()
    last = started
    while time.monotonic() - started < 600:
        if emulator.poll() is not None: raise RuntimeError('Emulator exited during boot')
        try:
            boot_state = adb(['shell', 'getprop', 'sys.boot_completed'], timeout=12, check=False).strip()
            if boot_state == '1': break
        except subprocess.TimeoutExpired:
            boot_state = 'ADB timed out'
        if time.monotonic() - last > 40:
            log('Android still booting after ' + str(round(time.monotonic() - started))
                + 's (' + (boot_state[:120] or 'system startup') + ')')
            last = time.monotonic()
        time.sleep(3)
    else: raise RuntimeError('Android boot timeout')
    assert adb(['shell', 'getprop', 'ro.kernel.qemu']).strip() == '1'
    report['boot_seconds'] = round(time.monotonic() - started, 1)
    log('Android booted after ' + str(report['boot_seconds']) + 's')
    if args.install_only:
        check_signed_upgrade()
        report['complete'] = True
        save()
        raise SystemExit(0)
    for setting in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'):
        adb(['shell', 'settings', 'put', 'global', setting, '0'])
    adb(['shell', 'settings', 'put', 'global', 'hide_error_dialogs', '1'])
    adb(['shell', 'settings', 'put', 'system', 'screen_off_timeout', '1800000'])
    adb(['shell', 'settings', 'put', 'secure', 'show_ime_with_hard_keyboard', '1'])
    report['input_methods'] = adb(['shell', 'ime', 'list', '-a', '-s'])
    report['selected_ime'] = adb(['shell', 'settings', 'get', 'secure', 'default_input_method']).strip()
    if args.archive_release: check_signed_upgrade()
    adb(['uninstall', 'app.tempo.podcasts.test'], check=False)
    adb(['uninstall', 'app.tempo.podcasts'], check=False)
    adb(['install', '--no-incremental', str(root / 'app/build/outputs/apk/debug/app-debug.apk')], timeout=180)
    adb(['install', '--no-incremental', str(root / 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk')], timeout=180)
    atom = ('atom', '240x432', '160')
    atom_l = ('atom-l', '640x1136', '320')
    f21 = ('f21', '480x640', '240')
    responsive = ('ResponsiveUiDeviceTest', 2)
    playback = ('PlaybackDeviceTest', 3)
    restart = ('OfflineRestartDeviceTest', 1)
    interrupted = ('ResilienceDeviceTest#interruptedHttpResumesAtNonzeroRange', 1)
    repeated_503 = ('ResilienceDeviceTest#repeatedPublisherFailuresRecoverAfterPlayerErrorWithoutAnotherTap', 1)
    search = ('SearchInputDeviceTest', 2)
    layouts = [(f21, [('ArtworkThemeDeviceTest', 1), ('PlaybackPathDeviceTest#failedControllerCanRetryThroughTheNormalPlayAction', 1)])]
    adb(['logcat', '-c'])
    for (model, size, density), groups in layouts:
        adb(['shell', 'wm', 'size', size]); adb(['shell', 'wm', 'density', density])
        adb(['shell', 'input', 'keyevent', 'KEYCODE_WAKEUP'])
        time.sleep(2)
        for test, expected in groups:
            log('Running ' + model + ' ' + test)
            if test == 'ArtworkThemeDeviceTest':
                adb(['shell', 'settings', 'put', 'system', 'font_scale', '1.3'])
                adb(['shell', 'settings', 'put', 'secure', 'high_text_contrast_enabled', '1'])
            else:
                adb(['shell', 'settings', 'put', 'system', 'font_scale', '1.0'])
                adb(['shell', 'settings', 'put', 'secure', 'high_text_contrast_enabled', '0'])
            started = time.monotonic()
            adb(['shell', 'am', 'force-stop', 'app.tempo.podcasts'])
            try:
                result = adb(['shell', 'am', 'instrument', '-w', '-e', 'class',
                    'app.tempo.podcasts.' + test,
                    'app.tempo.podcasts.test/androidx.test.runner.AndroidJUnitRunner'],
                    timeout=300, check=False)
            except subprocess.TimeoutExpired as error:
                result = str(error.stdout or '') + '\nInstrumentation timed out'
            (out / (model + '-' + test + '.txt')).write_text(result)
            match = re.search(r'OK \((\d+) tests?\)', result)
            passed = match is not None and int(match[1]) == expected
            report['groups'].append({'layout': model, 'class': test, 'passed': passed,
                'tests': int(match[1]) if match else 0, 'seconds': round(time.monotonic() - started, 1)})
            save(); log(('PASSED ' if passed else 'FAILED ') + result[-2200:])
        if any(g['passed'] and g['class'] == 'ArtworkThemeDeviceTest' for g in report['groups']):
            adb(['pull', '/sdcard/Android/data/app.tempo.podcasts/files/verification', str(out / 'ui')], timeout=120)
        if args.api == 30:
            with (out / (model + '.png')).open('wb') as screenshot:
                subprocess.run([str(sdk / 'platform-tools/adb'), '-s', serial, 'exec-out', 'screencap', '-p'],
                    env=env, stdout=screenshot, check=True, timeout=60)
    events = adb(['logcat', '-d', '-v', 'threadtime', '-s',
        'System.out', 'TestRunner', 'AndroidRuntime', 'ExoPlayerImplInternal'])
    (out / 'native-events.txt').write_text(events)
    if not args.archive_release: check_signed_upgrade()
    report['complete'] = (all(group['passed'] for group in report['groups'])
                          and report.get('offline_restart_playback', True))
except Exception as error:
    report['errors'].append(str(error)); log('Stopped: ' + str(error))
finally:
    save()
    emulator.terminate()
    try: emulator.wait(timeout=12)
    except subprocess.TimeoutExpired: emulator.kill()
    emulator_log.close()
raise SystemExit(0 if report['complete'] else 1)
