#!/usr/bin/env python3
"""Local build helper; uses an installed Gradle or TEMPO_GRADLE."""
import os, pathlib, shutil, subprocess, sys, urllib.parse
root=pathlib.Path(__file__).resolve().parents[1]
env=os.environ.copy()
toolchain=root.parent/'toolchain'
if (toolchain/'jdk').exists(): env['JAVA_HOME']=str(toolchain/'jdk')
if (toolchain/'android-sdk').exists(): env['ANDROID_HOME']=str(toolchain/'android-sdk')
gradle=env.get('TEMPO_GRADLE') or shutil.which('gradle') or str(toolchain/'gradle-8.14.3/bin/gradle')
args=[gradle,'--no-daemon','--console=plain','--max-workers=1','-Dorg.gradle.vfs.watch=false']
proxy=urllib.parse.urlparse(env.get('HTTPS_PROXY',env.get('https_proxy','')))
if proxy.hostname:
 for scheme in ['http','https']:args.extend(['-D'+scheme+'.proxyHost='+proxy.hostname,'-D'+scheme+'.proxyPort='+str(proxy.port or 80)])
 args.extend(['-Dhttp.nonProxyHosts=localhost|127.*|10.*','-Dhttps.nonProxyHosts=localhost|127.*|10.*'])
args+=sys.argv[1:] or [':app:assembleRelease',':app:testDebugUnitTest',':app:lintRelease']
raise SystemExit(subprocess.call(args,cwd=root,env=env))
