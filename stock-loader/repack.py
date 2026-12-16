import hashlib, lzma, sys, zipfile
from pathlib import Path
MAN="META-INF/compixel-natives/natives.properties"
ROOT="META-INF/compixel-natives/"
LIB="libskiko-linux-x64.so"
PART=ROOT+"r6-linux-x64-candidate.xz"
def sha(b):return hashlib.sha256(b).hexdigest()
def verify(official):
 z=zipfile.ZipFile(official)
 assert len(z.namelist())==len(set(z.namelist()))
 return z
def fields(z):
 return dict(x.split('=',1) for x in z.read(MAN).decode('ascii').splitlines() if x and not x.startswith('#'))
if __name__=="__main__":
 official,candidate,out=map(Path,sys.argv[1:])
 b=candidate.read_bytes()
 if len(b)<64 or b[:6]!=b'\x7fELF\x02\x01' or b[18:20]!=b'\x3e\0':raise SystemExit('expected Linux x86-64 ELF')
 with verify(official) as z:
  m=fields(z);h=sha(b)
  assert h!=m["linux-x64.sha256"],"candidate must be distinct from stock digest"
  assert PART not in z.namelist()
  m.update({"linux-x64.icu":"none","linux-x64.offset":"0","linux-x64.sha256":h,"linux-x64.size":str(len(b)),"linux-x64.stream":PART.removeprefix(ROOT)})
  m.pop("linux-x64.icuPatch",None)
  with zipfile.ZipFile(out,'w',allowZip64=True) as w:
   for info in z.infolist():
    p=info.filename
    data=("\n".join(k+'='+v for k,v in sorted(m.items()))+"\n").encode() if p==MAN else h.encode() if p==LIB+'.sha256' else z.read(info)
    w.writestr(info,data)
   info=zipfile.ZipInfo(PART,(1980,2,1,0,0,0))
   w.writestr(info,lzma.compress(b,preset=3))
 with zipfile.ZipFile(official) as a,zipfile.ZipFile(out) as c:
  assert set(c.namelist())==set(a.namelist())|{PART}
  for f in a.namelist():
   if f not in (MAN,LIB+'.sha256'):
    assert a.read(f)==c.read(f),f
  assert fields(c)["linux-x64.sha256"]==h and c.read(LIB+'.sha256').decode()==h
  assert lzma.decompress(c.read(PART))==b
 print(h)
