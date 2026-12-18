from pathlib import Path as P
import re,json,hashlib,csv,statistics,math,collections,sys
def read(f):return P(f).read_text(encoding='utf8').splitlines()
for row in read('freeze.txt'):
 digest,f=row.split()
 assert hashlib.sha256(P(f).read_bytes()).hexdigest().upper()==digest
index=json.loads(read('index.json')[0])
assert len(index)==len(set(x[4] for x in index))==len(set(x[5] for x in index))==57
sites={k:(addr,keys) for k,addr,*keys in map(str.split,read('sites.txt'))}
truth=read('truth.txt')
assert len(truth)==57
labs=[];screens=[];mapping={}
for i,line in enumerate(truth,1):
 platform,scene,noise,*tokens=line.split()
 tags=[]
 for j,item in enumerate(tokens,1):
  if item=='-':continue
  code,key=item.split(':')
  tag=f'S{i:02}-{j:02}'
  mapping[i,code]=tag
  kind='无地址' if key=='N' else '仅柜品牌' if key=='U' else '跨图重复' if i==55 or (i==48 and j in (3,4)) else '主样本'
  repeats={(23,1):2,(32,1):3,(34,3):2}.get((i,j),1)
  form='尾五位' if (i,j) in [(3,3),(54,1),(56,1)] else '取件码'
  labs.append([i,tag,form,key,kind,repeats,code])
  tags.append(kind)
 status='非快递' if not tags else '主评测' if '主样本' in tags else tags[0]
 screens.append([i,platform,scene,noise,status,len(tags),tags.count('主样本'),*index[i-1][2:4]])
print(collections.Counter(x[4] for x in labs),collections.Counter(x[4] for x in screens))
if not P('raw.jsonl').exists():sys.exit()
raw=list(map(json.loads,filter(str.strip,read('raw.jsonl'))))
assert [r['id'] for r in raw]==list(range(1,58)) and all('error' not in r for r in raw)
def clean(s):return re.sub(r'[^一-龥A-Z0-9]','',s.upper())
def grade(p,k,arm):
 if p is None:return '漏码'
 s=clean(p[arm])
 if not s:return '空址'
 addr,keys=sites[k]
 if not all(re.search(q,s) for q in keys):return '未匹配'
 if clean(addr) in s:return '完整'
 return '站点'

arms=[('pred','on'),('pred','rank'),('pred','normalized'),('pred','history'),('fused','history'),('repaired','repair')]
names=['原版','评分拼接','词级纠错及商家过滤','历史近似匹配','选择性高清融合','单码续行及验证码过滤']
def match(r,c,key,arm):
 source,field=arm
 p=next((p for p in r[source] if p['code'].upper()==c and p['type']=='pickup_parcel'),None)
 return grade(p,key,field)
def ok(x):return x in ('完整','站点')
rows=[[i,t,'多码' if screens[i-1][5]>1 else '单码',*[match(raw[i-1],c,k,a) for a in arms]]
      for i,t,f,k,kind,n,c in labs if kind=='主样本']
def export(file,header,items):
 with open(file,'w',encoding='utf-8-sig',newline='') as f:
  w=csv.writer(f);w.writerow(header);w.writerows(items)
export('targets.csv',['图号','目标','版式',*names],rows)
timings=[[r['id'],int(r['retry']),int(r['used']),r['ms'],r['rankMs'],r['hdMs'],r['ms']+r['rankMs']+r['hdMs']+r['repairMs'],r['added'],r['filled'],r['repairMs']] for r in raw]
export('timing.csv',['图号','高清触发','高清采用','原版ms','评分增量ms','高清增量ms','总计ms','新增码','补空址','续行及过滤ms'],timings)
report=[]
for j,(source,field) in enumerate(arms):
 col=j+3
 for g in ['全部','单码','多码']:
  sub=[x for x in rows if g=='全部' or x[2]==g]
  values=[x[col] for x in sub]
  count=sum(map(ok,values))
  report.append([names[j],g,len(sub),count,round(count/len(sub)*100,2),*[values.count(k) for k in ('完整','漏码','空址','未匹配')]])
  print(report[-1])
 hits=[p for r in raw if r['id'] in (7,17,26,40) for p in r[source] if p['type']=='pickup_parcel']
 print('no-address filled',sum(bool(p[field]) for p in hits),'of',len(hits))
 print('new',sum(not ok(x[3]) and ok(x[col]) for x in rows),'lost',[x[1] for x in rows if ok(x[3]) and not ok(x[col])])
 print('all correct',sum(all(ok(x[col]) for x in rows if x[0]==i) for i in set(x[0] for x in rows)))
 print('unpaired parcel predictions',sum(p['type']=='pickup_parcel' and (r['id'],p['code'].upper()) not in mapping for r in raw for p in r[source]))
export('summary.csv',['策略','范围','目标数','命中','准确率%','完整','漏码','空址','非空未匹配'],report)
print('retry/used',sum(x[1] for x in timings),sum(x[2] for x in timings))
for j in (3,4,5,6,9):
 t=[x[j] for x in timings]
 print('ms',j,statistics.mean(t),statistics.median(t),sorted(t)[54])
