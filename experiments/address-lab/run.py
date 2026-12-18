"""Run from a private working directory with index.json. No labels are read."""
import sys,os,json,subprocess as sp,time,hashlib,pathlib
P=pathlib.Path
adb=os.environ.get('ADB',str(P(os.environ['LOCALAPPDATA'])/'Android/Sdk/platform-tools/adb.exe'))
pkg='com.pickupcode.app.addresslab'
def call(*args,data=None):
 return sp.check_output([adb,*args],input=data,timeout=150).decode('utf8').strip()
def private(*args,data=None):return call('shell','-T','run-as',pkg,*args,data=data)
base=P(sys.argv[1])
index=json.loads(P('index.json').read_text())
assert len(index)==57 and [r[0] for r in index]==list(range(1,58))
assert not P('raw.jsonl').exists()


for i,name,w,h,sha,pixel in index:
  f=base/name
  assert f.parent==base and hashlib.sha256(f.read_bytes()).hexdigest()==sha

apk='lab/app/build/outputs/apk/debug/app-debug.apk'
if 'Success' not in call('install','-r',apk): raise RuntimeError('install')
assert 'android.permission.INTERNET' not in call('shell','dumpsys','package',pkg)
print('Installed',flush=True)
meta={k:call('shell','getprop',k) for k in ['ro.product.model','ro.build.version.release','ro.product.cpu.abi']}
meta['apk']=hashlib.sha256(P(apk).read_bytes()).hexdigest()
P('device.json').write_text(json.dumps(meta))
private('mkdir','-p','files')
assert not private('ls','files'), 'Nonempty experiment directory'
try:
 for i,name,w,h,sha,pixel in index:
  sp.run([adb,'exec-in','run-as',pkg,'dd',f'of=files/{i}.img','bs=65536'],input=(base/name).read_bytes(),check=True,timeout=20,stdout=sp.DEVNULL)
  assert private('sha256sum',f'files/{i}.img').split()[0]==sha,i
 assert len(private('ls','files').splitlines())==57
 print(call('shell','am','start','-W','-n',pkg+'/com.pickupcode.app.Batch'),flush=True)
 for j in range(600):
  time.sleep(2)
  if 'done' in private('ls','files').splitlines(): break
  if j%5==0:print(private('wc','-l','files/out'),flush=True)
 else:
  P('partial.jsonl').write_bytes(private('cat','files/out').encode('utf8'))
  raise TimeoutError('Incomplete data in partial.jsonl')
 raw=private('cat','files/out')
 P('raw.jsonl').write_bytes(raw.encode('utf8'))
 rows=list(map(json.loads,raw.splitlines()))
 assert [x['id'] for x in rows]==list(range(1,58))
 print('rows',len(rows),'errors',[(x['id'],x['error']) for x in rows if 'error' in x])
finally:
 print('Clear',call('shell','pm','clear',pkg))
 print('Retained',bool(call('shell','pm','path',pkg)),'remaining',private('ls'))
