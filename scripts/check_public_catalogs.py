#!/usr/bin/env python3
from pathlib import Path
import concurrent.futures,json,urllib.request
root=Path(__file__).resolve().parents[1];out=root/'verification/v1.2.0';out.mkdir(parents=True,exist_ok=True)
def check(pair):
 provider,url=pair
 try:
  with urllib.request.urlopen(urllib.request.Request(url,headers={'User-Agent':'Tempo/1.2 Android podcast reader','Accept':'application/json'}),timeout=25) as response:body=response.read(2*1024*1024)
  data=json.loads(body);items=data['data'] if isinstance(data,dict) else data
  (out/(provider+'-public-catalog.json')).write_bytes(body)
  return provider,{'status':'ok','items':len(items),'artwork_items':sum(bool(x.get('smallImageURL') or x.get('logo_url')) for x in items)}
 except Exception as error:return provider,{'status':str(error)}
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:results=dict(pool.map(check,[('fyyd','https://api.fyyd.de/0.2/feature/podcast/hot'),('gpodder','https://gpodder.net/toplist/30.json')]))
(out/'public-api-check.json').write_text(json.dumps(results,indent=2));print(json.dumps(results))
