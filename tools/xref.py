import json, bisect, struct
from elftools.elf.elffile import ELFFile
from capstone import Cs, CS_ARCH_ARM64, CS_MODE_ARM

OUT='/tmp/out/'
lits=json.load(open(OUT+'stringliteral.json'))
sc=json.load(open(OUT+'script.json'))
meths=sorted((m['Address'],m['Name']) for m in sc['ScriptMethod'])
maddrs=[a for a,_ in meths]
def meth_at(a):
    i=bisect.bisect_right(maddrs,a)-1
    if i<0: return '?'
    return '%s @%x'%(meths[i][1],meths[i][0])

def find_lit(s):
    for i,e in enumerate(lits):
        if s in e.get('value',''): return i,int(e['address'],16)
    return None,None

idx,va=find_lit('uninstall this version')
cidx,cva=find_lit('FaCssLoginCalendarView.BuyEliteInStore')
print('TARGET',idx,hex(va) if va else None)
print('CAL_LIT',cidx,hex(cva) if cva else None)

f=open(OUT+'libil2cpp.so','rb'); elf=ELFFile(f)
secs=[s for s in elf.iter_sections() if (s['sh_flags'] & 0x4) and s['sh_size']>0]
print('EXEC_SECS',[(s.name,hex(s['sh_addr']),hex(s['sh_offset']),hex(s['sh_size'])) for s in secs])
md=Cs(CS_ARCH_ARM64,CS_MODE_ARM); md.detail=True

def sec_for(a):
    for s in secs:
        if s['sh_addr']<=a<s['sh_addr']+s['sh_size']: return s
    return None

def disasm_range(addr,count=100):
    s=sec_for(addr)
    if not s: return
    f.seek(s['sh_offset']+addr-s['sh_addr']); code=f.read(count*4)
    for ins in md.disasm(code,addr):
        print('  ',hex(ins.address),ins.mnemonic,ins.op_str)

cal=next((m['Address'] for m in sc['ScriptMethod'] if m['Name']=='FaCssLoginCalendarView$$BuyEliteInStore'),None)
print('CAL_METHOD',hex(cal) if cal else None)
if cal: disasm_range(cal,90)

hits=[]; ptr=[]
for s in secs:
    f.seek(s['sh_offset']); data=f.read(s['sh_size']); base=s['sh_addr']
    for i in range(0,len(data)-4,4):
        w=struct.unpack_from('<I',data,i)[0]
        if (w & 0x7F800000)==0x52800000 and ((w>>21)&3)==0 and ((w>>5)&0xFFFF)==idx:
            hits.append((base+i,w&0x1F,'movz'))
        elif (w & 0x7F800000)==0x12800000 and ((w>>21)&3)==0 and ((~(w>>5))&0xFFFF)==idx:
            hits.append((base+i,w&0x1F,'movn'))
    regs={}
    for ins in md.disasm(data,base):
        m=ins.mnemonic; ops=ins.operands
        if m=='adrp' and len(ops)==2 and ops[0].type==1 and ops[1].type==2:
            regs[ops[0].reg]=ops[1].imm
        elif m in ('add','sub') and len(ops)==3 and ops[1].type==1 and ops[2].type==2:
            rn=ops[1].reg
            if rn in regs:
                v=regs[rn]+(ops[2].imm if m=='add' else -ops[2].imm)
                if v==va: ptr.append((ins.address,'add'))
        elif m.startswith('ldr') and len(ops)==2 and ops[1].type==3:
            mem=ops[1].mem
            if mem.base in regs:
                v=regs[mem.base]+mem.disp
                if v==va: ptr.append((ins.address,'ldr'))

print('IMM_HITS',len(hits))
for a,r,k in hits[:20]: print('HIT',hex(a),k,'r%d'%r,meth_at(a))
print('PTR_HITS',len(ptr))
for a,k in ptr[:20]: print('PTRHIT',hex(a),k,meth_at(a))

def bl_after(a,dist=14):
    s=sec_for(a)
    if not s: return []
    f.seek(s['sh_offset']+a-s['sh_addr']); code=f.read(dist*4)
    out=[]
    for ins in md.disasm(code,a):
        if ins.mnemonic=='bl' and ins.operands and ins.operands[0].type==2:
            out.append((hex(ins.address),hex(ins.operands[0].imm)))
    return out[:2]

def win(a,before=8,after=12):
    s=sec_for(a)
    if not s: return
    st=max(s['sh_addr'],a-before*4)
    f.seek(s['sh_offset']+st-s['sh_addr']); code=f.read((a-st)+after*4)
    for ins in md.disasm(code,st):
        print('>>' if ins.address==a else '  ',hex(ins.address),ins.mnemonic,ins.op_str)

for a,r,k in hits[:6]:
    print('--- win',hex(a),meth_at(a),'bl',bl_after(a)); win(a)
for a,k in ptr[:6]:
    print('--- ptr win',hex(a),k,meth_at(a),'bl',bl_after(a)); win(a)
