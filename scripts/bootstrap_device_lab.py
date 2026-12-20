#!/usr/bin/env python3
"""Restore free official Android emulator, platform-tools and API30 AOSP image; no app secrets needed."""
from pathlib import Path
import argparse, concurrent.futures, hashlib, json, os, stat, urllib.request, xml.etree.ElementTree as ET, zipfile
parser=argparse.ArgumentParser()
parser.add_argument('--api',type=int,choices=(30,34),default=30)
parser.add_argument('--tag',choices=('default','aosp_atd'),default='default')
options=parser.parse_args()
api=str(options.api);tag=options.tag;avd_name='tempo-f21-api'+api
root=Path(__file__).resolve().parents[1].parent
sdk=root/'toolchain/android-sdk';downloads=root/'toolchain/downloads';downloads.mkdir(parents=True,exist_ok=True)
BASE='https://dl.google.com/android/repository/'
image_base=BASE+'sys-img/'+('aosp_atd' if tag=='aosp_atd' else 'android')+'/'
def packages(url):
 with urllib.request.urlopen(url,timeout=60) as response:return ET.fromstring(response.read())
def select(document,path,base):
 for package in document.findall('remotePackage'):
  if package.attrib.get('path')!=path:continue
  channel=package.find('channelRef')
  if channel is not None and channel.attrib.get('ref')!='channel-0':continue
  for archive in package.findall('./archives/archive'):
   host=archive.findtext('host-os')
   if host not in (None,'linux'):continue
   complete=archive.find('complete');checksum=complete.find('checksum');return {'path':path,'url':base+complete.findtext('url'),'checksum':checksum.text,'algorithm':checksum.attrib.get('type','sha1'),'size':int(complete.findtext('size')),'revision':ET.tostring(package.find('revision'),encoding='unicode')}
 raise RuntimeError('Official SDK package not found: '+path)
def install(item):
 archive=downloads/item['url'].split('/')[-1]
 if not archive.exists():urllib.request.urlretrieve(item['url'],archive)
 digest=hashlib.new(item['algorithm'])
 with archive.open('rb') as source:
  for chunk in iter(lambda:source.read(1024*1024),b''):digest.update(chunk)
 if digest.hexdigest()!=item['checksum']:raise RuntimeError('Checksum failed: '+item['path'])
 dest=sdk if item['path'] in ('emulator','platform-tools') else sdk/('system-images/android-'+api)/tag
 dest.mkdir(parents=True,exist_ok=True)
 with zipfile.ZipFile(archive) as source:
  for entry in source.infolist():
   target=dest/entry.filename
   if not target.resolve().is_relative_to(dest.resolve()):raise RuntimeError('Archive path')
   mode=entry.external_attr>>16
   if stat.S_ISLNK(mode):
    target.parent.mkdir(parents=True,exist_ok=True)
    if not target.exists():target.symlink_to(source.read(entry).decode())
   else:
    source.extract(entry,dest)
    if mode:target.chmod(mode&0o777)
 print('Installed '+item['path'],flush=True)
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
 standard=pool.submit(packages,BASE+'repository2-1.xml');images=pool.submit(packages,image_base+'sys-img2-1.xml')
 catalog=standard.result();system=images.result()
 selected=[select(catalog,'emulator',BASE),select(system,'system-images;android-'+api+';'+tag+';x86_64',image_base)]
 if not (sdk/'platform-tools/adb').exists():selected.insert(1,select(catalog,'platform-tools',BASE))
 (root/'device-toolchain.json').write_text(json.dumps(selected,indent=2))
 for _ in pool.map(install,selected):pass
avd=root/('toolchain/avds/'+avd_name+'.avd');avd.mkdir(parents=True,exist_ok=True)
(avd/'config.ini').write_text('''AvdId='''+avd_name+'''
PlayStore.enabled=false
abi.type=x86_64
avd.ini.displayname=Tempo F21
avd.ini.encoding=UTF-8
hw.cpu.arch=x86_64
hw.cpu.ncore=2
hw.ramSize=1536
hw.lcd.width=480
hw.lcd.height=640
hw.lcd.density=240
hw.keyboard=yes
hw.dPad=yes
hw.mainKeys=yes
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.audioInput=no
hw.audioOutput=no
hw.sdCard=no
disk.dataPartition.size=1536M
image.sysdir.1=system-images/android-'''+api+'''/'''+tag+'''/x86_64/
showDeviceFrame=no
skin.dynamic=yes
skin.name=480x640
''')
registry=Path.home()/'.config/.android/avd';registry.mkdir(parents=True,exist_ok=True)
(registry/(avd_name+'.ini')).write_text('avd.ini.encoding=UTF-8\npath='+str(avd)+'\ntarget=android-'+api+'\n')
print('Native device lab restored. Start only after Gradle builds have completed.',flush=True)
