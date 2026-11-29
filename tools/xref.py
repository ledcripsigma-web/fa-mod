import json, bisect, struct, base64, hashlib, re, sys
from elftools.elf.elffile import ELFFile
from capstone import Cs, CS_ARCH_ARM64, CS_MODE_ARM

OUT='/tmp/out/'
lits=json.load(open(OUT+'stringliteral.json'))
needle='uninstall this version'
idx=va=None
for i,e in enumerate(lits):
    if needle in e.get('value',''):
        idx=i; va=int(e['address'],16); break
print('LITERAL_INDEX',idx,'VA',hex(va) if va else None)
sc=json.load(open(OUT+'script.json'))
meths=sorted((m['Address'],m['Name']) for m in sc['ScriptMethod'])
maddrs=[a for a,_ in meths]
def meth_at(a):
    i=bisect.bisect_right(maddrs,a)-1
    if i<0: return '?'
    return '%s @%x'%(meths[i][1],meths[i][0])

f=open(OUT+'libil2cpp.so','rb'); elf=ELFFile(f)
sec=elf.get_section_by_name('.text')
base=sec['sh_addr']; off=sec['sh_offset']; size=sec['sh_size']
print('TEXT',hex(base),hex(off),hex(size))
f.seek(off); data=f.read(size)
md=Cs(CS_ARCH_ARM64,CS_MODE_ARM)
md.detail=True

hits=[]
for i in range(0,len(data)-4,4):
    w=struct.unpack_from('<I',data,i)[0]
    if (w & 0x7F800000)==0x52800000 and ((w>>21)&3)==0:
        if ((w>>5)&0xFFFF)==idx: hits.append((base+i,w&0x1F,'movz'))
    elif (w & 0x7F800000)==0x12800000 and ((w>>21)&3)==0:
        if ((~(w>>5))&0xFFFF)==idx: hits.append((base+i,w&0x1F,'movn'))
print('IMM_HITS',len(hits))

adrp_hits=[]; regs={}; bl_stream=[]
for ins in md.disasm(data,base):
    m=ins.mnemonic; ops=ins.operands
    if m=='adrp' and len(ops)==2 and ops[0].type==1 and ops[1].type==2:
        regs[ops[0].reg]=ops[1].imm
    elif m in ('add','sub') and len(ops)==3 and ops[1].type==1 and ops[2].type==2:
        rn=ops[1].reg
        if rn in regs:
            val=regs[rn]+(ops[2].imm if m=='add' else -ops[2].imm)
            if val==va: adrp_hits.append((ins.address,ops[0].reg))
    if m=='bl' and ops and ops[0].type==2:
        bl_stream.append((ins.address,ops[0].imm))
print('ADRP_HITS',len(adrp_hits),[(hex(a),r) for a,r in adrp_hits[:10]])

def bl_after(addr,dist=12):
    out=[]
    for a,t in bl_stream:
        if a<=addr: continue
        if a-addr>dist*4: break
        out.append((hex(a),hex(t)))
    return out[:3]

seen=set()
for a,r,k in hits:
    if (a,r) in seen: continue
    seen.add((a,r))
    print('HIT',hex(a),k,'r%d'%r,'method',meth_at(a),'bl',bl_after(a))
for a,r in adrp_hits:
    print('PTRHIT',hex(a),'method',meth_at(a),'bl',bl_after(a))

def win(addr,before=10,after=16):
    s=max(base,addr-before*4)
    f.seek(off+(s-base)); c=f.read((addr-s)+after*4)
    for ins in md.disasm(c,s):
        print('>>' if ins.address==addr else '  ',hex(ins.address),ins.mnemonic,ins.op_str)
for a,r,k in hits[:5]:
    print('--- window',hex(a),meth_at(a)); win(a)
for a,r in adrp_hits[:3]:
    print('--- ptr window',hex(a),meth_at(a)); win(a)

try:
    txt=open(OUT+'cert.txt').read()
    m=re.search(r'SHA256:\s*([0-9A-Fa-f:]+)',txt)
    if m:
        hx=m.group(1).replace(':','').lower(); raw=bytes.fromhex(hx)
        cands={hx,hx.upper(),':'.join(hx[i:i+2] for i in range(0,len(hx),2)).upper(),':'.join(hx[i:i+2] for i in range(0,len(hx),2))}
        cands.add(base64.b64encode(raw).decode()); cands.add(hashlib.sha1(raw).hexdigest())
        print('CERT_SHA256',hx)
        for i,e in enumerate(lits):
            if e.get('value','') in cands: print('CERT_LITERAL_MATCH',i,repr(e['value']))
except Exception as ex:
    print('cert check err',ex)

for i,e in enumerate(lits):
    v=e.get('value','')
    if any(k in v for k in ['official install','flagged','redownload the game','AUTH-BANNED','security error has been detected']):
        print('STR',i,repr(v)[:200])
