"""FGM-148 Javelin command launch unit: gun (battery, grips, latch) + sight attachment (housing, optics). The launch tube is
the round (wflib `fgm_148`), seated on `ma_rocket`. Shapes: Army FM 3-22.37 figures.

python3 tools/javelin_clu.py"""
import json, pathlib, struct
import numpy as np
from PIL import Image
P=pathlib.Path(__file__).resolve().parents[1]/'content/packs'; N=32; CREASE=.83; FOLD=None
PAD,PLATE,FOAM,RUB,HOUS,LENS='#3a3d3d','#8d8a72','#2a2c2d','#17181a','#3d4438','#3b2f52'; BLK,STEEL,DK,GLASS='#26282a','#8b8e90','#5d6063','#2c3a44'
class M:
    def __init__(s): s.P=[];s.Q=[];s.C=[];s.I=[]
    def lathe(s,parts,at=(0,0),n=N):
        seg=[(a,b,c) for c,p in parts for a,b in zip(p,p[1:]) if abs(a[0]-b[0])+abs(a[1]-b[1])>1e-6]; F=[np.array([b[0]-a[0],a[1]-b[1]])/np.hypot(b[0]-a[0],b[1]-a[1]) for a,b,_ in seg]; an=np.linspace(0,2*np.pi,n+1)
        def bl(i,j):
            if not 0<=j<len(F) or F[i]@F[j]<CREASE: return F[i]
            v=F[i]+F[j]; return v/np.linalg.norm(v)
        for i,(a,b,c) in enumerate(seg):
            k=len(s.P)
            for t in an:
                for (z,r),m in((a,bl(i,i-1)),(b,bl(i,i+1))): s.P.append((r*np.cos(t)+at[0],r*np.sin(t)+at[1],z)); s.Q.append((m[0]*np.cos(t),m[0]*np.sin(t),m[1])); s.C.append(c)
            for j in range(k,k+2*n,2): s.I+=[x for x,q in(((j,j+2,j+3),a[1]>0),((j,j+3,j+1),b[1]>0)) if q]
    def hexa(s,V,c,R=np.eye(3)):   # 8 corners: 0-3 one face, 4-7 the opposite
        V=np.array(V,float)
        for f in((0,1,2,3),(7,6,5,4),(1,5,6,2),(0,4,5,1),(3,2,6,7),(0,3,7,4)):
            q=V[list(f)]; m=np.cross(q[2]-q[0],q[3]-q[1]); m/=np.linalg.norm(m)
            if m@(q.mean(0)-V.mean(0))<0: q=q[::-1]; m=-m
            k=len(s.P); s.P+=[tuple(R@x) for x in q]; s.Q+=[tuple(R@m)]*4; s.C+=[c]*4; s.I+=[(k,k+1,k+2),(k,k+2,k+3)]
    def box(s,lo,hi,c,R=np.eye(3)): (x,y,z),(X,Y,Z)=lo,hi; s.hexa([(x,y,z),(X,y,z),(X,Y,z),(x,Y,z),(x,y,Z),(X,y,Z),(X,Y,Z),(x,Y,Z)],c,R)
    def prism(s,poly,a,b,c,ax=2,cut=0.):   # convex polygon along axis ax, ends chamfered by cut; ax 2: (x,y), 0: (y,z), 1: (z,x)
        p=np.array(poly,float); area=np.sum(p[:,0]*np.roll(p[:,1],-1)-np.roll(p[:,0],-1)*p[:,1]); p=p if area>0 else p[::-1]; o=p.mean(0); q=o+(p-o)*(1-cut/np.linalg.norm(p-o,axis=1)[:,None]); L=[(q,a),(p,a+cut),(p,b-cut),(q,b)] if cut else [(p,a),(p,b)]
        v=lambda xy,z: np.roll([xy[0],xy[1],z],{2:0,0:1,1:2}[ax])
        def face(f):
            f=np.array(f); m=np.cross(f[1]-f[0],f[2]-f[0]); m/=np.linalg.norm(m); k=len(s.P); s.P+=[tuple(x) for x in f]; s.Q+=[tuple(m)]*len(f); s.C+=[c]*len(f); s.I+=[(k,k+i,k+i+1) for i in range(1,len(f)-1)]
        for (g,y),(h,z) in zip(L,L[1:]):
            for i in range(len(p)): j=(i+1)%len(p); face([v(g[i],y),v(g[j],y),v(h[j],z),v(h[i],z)])
        face([v(x,L[0][1]) for x in L[0][0][::-1]]); face([v(x,L[-1][1]) for x in L[-1][0]])
    def turned(s,parts,at,axis,n=20):   # lathe from `at` along `axis`
        k=len(s.P); s.lathe(parts,n=n); w=np.array(axis,float); w/=np.linalg.norm(w); u=np.cross([0,1,0] if abs(w[1])<.9 else [1,0,0],w); u/=np.linalg.norm(u); R=np.stack([u,np.cross(w,u),w],1); s.P[k:]=[tuple(R@x+at) for x in np.array(s.P[k:])]; s.Q[k:]=[tuple(R@x) for x in np.array(s.Q[k:])]
    def fins(s,n,plan,t,c,off=0.,cant=0.,tip=None):   # plan: 4 x (radius, z): root rear, tip rear, tip front, root front
        tt=t if tip is None else tip
        if FOLD: plan=[(min(r,FOLD),z) for r,z in plan]; cant=0; plan[1:3]=[(FOLD,plan[1][1]),(FOLD,plan[2][1])]
        for h in range(n):
            a=np.radians(off+360*h/n); R=np.array([[np.cos(a),-np.sin(a),0],[np.sin(a),np.cos(a),0],[0,0,1]]); g=np.tan(np.radians(cant)); zc=np.mean([p[1] for p in plan]); w=(t,tt,tt,t)
            s.hexa([(r,-w[i]/2+(z-zc)*g,z) for i,(r,z) in enumerate(plan)]+[(r,w[i]/2+(z-zc)*g,z) for i,(r,z) in enumerate(plan)],c,R)
    def arrays(s):
        cs=list(dict.fromkeys(s.C)); P,Q,I=np.array(s.P),np.array(s.Q),np.array(s.I); w=np.cross(P[I[:,1]]-P[I[:,0]],P[I[:,2]]-P[I[:,0]]); fl=(w*Q[I].mean(1)).sum(1)<0; I[fl]=I[fl][:,::-1]; return P,Q,[cs.index(c) for c in s.C],I,cs
def frame(): return 215,lambda x0,y0,x1,y1,k: [(x0+k,y0),(x1-k,y0),(x1,y0+k),(x1,y1-k),(x1-k,y1),(x0+k,y1),(x0,y1-k),(x0,y0+k)]
# tube frame, mm: aft end z 0, nose +Z, y up, left +X
def optics():
    m=M(); X,ch=frame()
    m.prism(ch(132,-150,330,62,12),806,946,HOUS,cut=5); m.prism(ch(150,-138,312,50,8),944,956,DK,cut=3)
    # foam: top bumper with recess, left shell
    m.prism(ch(118,56,346,72,6),780,964,FOAM,cut=4)
    for a,b,c,d in((118,346,780,808),(118,346,936,964),(118,152,806,938),(312,346,806,938)): m.prism([(c,a),(d,a),(d,b),(c,b)],70,98,FOAM,ax=1,cut=5)
    for x in range(166,300,22): m.box((x,71,816),(x+12,79,928),HOUS)   # recess: ribs, data plate
    m.box((206,79,846),(262,81,886),PLATE)
    for x in(134,330): m.box((x-7,97,800),(x+7,100,944),PAD)
    for y in(66,76,86): m.box((136,y,777),(328,y+4,781),PAD)   # rear bumper grip lines
    m.box((262,-6,802),(314,34,807),PLATE); m.box((266,-2,800),(310,30,803),BLK)
    for x,y in((142,-140),(320,-140),(142,40),(320,40)): m.turned([(STEEL,[(0,0),(0,6),(4,5),(4,0)])],(x,y,806),(0,0,-1),8)   # housing screws
    m.prism([(328,-104),(372,-92),(404,-48),(404,40),(384,70),(328,70)],784,960,FOAM,cut=8)
    m.lathe([(DK,[(944,52),(962,52)]),(HOUS,[(962,52),(962,57),(1000,57)]),(DK,[(1000,57),(1003,55),(1007,55),(1010,57)]),(RUB,[(1010,57),(1010,61),(1040,64),(1040,55),(1020,52)]),(LENS,[(1020,52),(1023,30),(1024,0)])],at=(246,-52),n=36)   # thermal objective
    m.lathe([(BLK,[(950,20),(976,20),(976,15.5),(966,15)]),(GLASS,[(966,15),(967,0)])],at=(170,26),n=22); m.lathe([(BLK,[(950,11),(966,11),(966,8),(960,8)]),(GLASS,[(960,8),(960,0)])],at=(203,30),n=16)   # day sight
    m.turned([(DK,[(0,0),(0,17),(6,20)])]+[(c,[(z,r),(z,q),(z+6,q)]) for z,c,r,q in((6+6*i,STEEL if i%2 else DK,17+3*(1-i%2),17+3*(i%2)) for i in range(16))]+[(DK,[(102,20),(108,14),(108,0)])],(164,-116,972),(0,1,0),20)   # cooler
    m.turned([(RUB,[(0,0),(0,52),(6,60),(18,60),(18,54),(8,50),(8,0)])],(262,-178,1002),(0,-.35,1),28); m.box((252,-126,996),(272,-108,1034),RUB)
    m.turned([(DK,[(0,30),(14,30)]),(HOUS,[(14,30),(14,26),(52,26)]),(DK,[(52,26),(52,29),(62,29),(62,26)]),(RUB,[(62,26),(74,27),(92,36),(112,43),(114,40),(92,30),(76,20)])],(X,8,808),(0,0,-1),28)   # eyepiece
    for x,y in((168,-60),(168,-88),(286,-30),(286,-58),(286,-86)): m.turned([(BLK,[(0,0),(0,8),(9,7),(9,0)])],(x,y,806),(0,0,-1),12)   # rear controls
    m.box((196,-96,798),(256,-52,807),BLK)
    return m
def body():
    m=M(); X,ch=frame()
    m.prism([(104,-20),(134,-26),(134,26),(104,20)],820,910,DK)   # latch onto the tube's rail
    m.prism(ch(158,-196,322,-148,14),812,936,DK,cut=6)   # battery
    for x in(150,306):   # hand grips, triggers
        m.box((x-17,-178,816),(x+17,-146,872),DK)
        for a,b,c,d,e in((-176,826,868,-232,-8),(-232,818,860,-292,-10)):
            P=[(x-14,a,b),(x+14,a,b),(x+14,a,c),(x-14,a,c)]; m.hexa(P+[(q[0],d,q[2]+e) for q in P],RUB)
        m.hexa([(x-4,-186,872),(x+4,-186,872),(x+4,-186,882),(x-4,-186,882),(x-4,-222,872),(x+4,-222,872),(x+4,-222,878),(x-4,-222,878)],STEEL)
        m.hexa([(x-3,-178,900),(x+3,-178,900),(x+3,-178,905),(x-3,-178,905),(x-3,-232,866),(x+3,-232,866),(x+3,-232,872),(x-3,-232,872)],BLK); m.box((x-3,-182,866),(x+3,-177,905),BLK)
    return m
T=np.array([103.,-11.,501.])   # eyepiece on the cheek / sight line
G=lambda p: (np.array(p,float)*[-1,1,-1]+T)/1000
MOUNT=np.array([-.06,.04,-.4])
GRAB=G((0,-95,900))   # left hand under the incoming tube; the round hangs off it
class Glb:
    def __init__(s): s.b=b''; s.v=[]; s.a=[]
    def add(s,x,t,ty,tg,mm=False):
        x=np.asarray(x).astype(t); s.v.append(dict(buffer=0,byteOffset=len(s.b),byteLength=x.nbytes,target=tg)); d=dict(bufferView=len(s.v)-1,componentType=5123 if t=='<u2' else 5126,count=len(x),type=ty)
        if mm: d.update(min=x.min(0).tolist(),max=x.max(0).tolist())
        s.a.append(d); s.b+=x.tobytes(); s.b+=b'\0'*(-len(s.b)%4); return len(s.a)-1
    def prim(s,pos,nrm,uv,idx,mat): return dict(attributes=dict(POSITION=s.add(pos,'<f4','VEC3',34962,True),NORMAL=s.add(nrm,'<f4','VEC3',34962),TEXCOORD_0=s.add(uv,'<f4','VEC2',34962)),indices=s.add(np.reshape(idx,(-1,1)),'<u2','SCALAR',34963),material=mat)
    def write(s,p,g):
        g.update(asset=dict(version='2.0',generator='MineAssault tools'),scene=0,scenes=[dict(nodes=[0])],buffers=[dict(byteLength=len(s.b))],bufferViews=s.v,accessors=s.a)
        t=json.dumps(g,separators=(',',':')).encode(); t+=b' '*(-len(t)%4); p.write_bytes(struct.pack('<4sIIII',b'glTF',2,28+len(t)+len(s.b),len(t),0x4E4F534A)+t+struct.pack('<II',len(s.b),0x004E4942)+s.b)
def part(g,m,at,mat): p,q,c,i,cs=m.arrays(); return g.prim(G(p)-at,q*[-1,1,-1],[((k+.5)/len(cs),.5) for k in c],i,mat),cs
def tex(cs,ns,rel):
    im=Image.new('RGB',(len(cs),1)); [im.putpixel((i,0),tuple(bytes.fromhex(c[1:]))) for i,c in enumerate(cs)]; im.save(P/{'ma_launch':'ma_defaults_launchers','ma_launcher_optics':'ma_launcher_optics','ma_snipers':'ma_defaults_snipers'}[ns]/'assets'/ns/rel)
    return dict(uri='../'+rel,mimeType='image/png',extras=dict(resourceLocation=f'{ns}:{rel}'))
def look(ns,rels): return dict(materials=[dict(name=n,pbrMetallicRoughness=dict(baseColorTexture=dict(index=i),metallicFactor=0.,roughnessFactor=r)) for i,(n,r,_) in enumerate(rels)],textures=[dict(source=i,sampler=0) for i in range(len(rels))],samplers=[dict(magFilter=9728,minFilter=9728)],images=[tex(c,ns,x) for _,_,(x,c) in rels])
def gun():
    p=P/'ma_defaults_launchers/assets/ma_launch/models/javelin.glb'; b=p.read_bytes(); old=json.loads(b[20:20+struct.unpack('<I',b[12:16])[0]])['nodes']; g=Glb(); prim,cs=part(g,body(),np.zeros(3),0)
    tube=lambda z,y=0,x=0: G((x,y,z)).tolist(); at=dict(muzzle=tube(1200),breech=tube(0),eject=tube(600),butt=tube(520,-104),grip_right=tube(842,-236,150),grip_left=tube(842,-236,306),mount_socket_barrel=tube(1200),load_socket=GRAB.tolist(),held_round=GRAB.tolist(),rocket=tube(0))
    ns=[dict(name='javelin',extras=dict(mineassaultRole='root',mineassaultMotionTarget='weapon')),dict(name='clu grips',mesh=0)]
    for n in old:
        if not n.get('name','').startswith(('ma_','mineassault_')) or n['name'].endswith('_guess'): continue
        n=dict(n); k=n['name'][3:]
        if k in at: n['translation']=at[k]
        if 'extras' in n: n['extras']={a:c for a,c in n['extras'].items() if a in('mineassaultRole','mineassaultInterface','mineassaultMotionTarget')}
        if k=='held_round': n['extras'].update(mineassaultRoundBase=(G((0,0,0))-GRAB).tolist(),mineassaultRoundNose=(G((0,0,1200))-GRAB).tolist())
        ns.append(n)
    ns[0]['children']=list(range(1,len(ns))); g.write(p,dict(nodes=ns,meshes=[dict(primitives=[prim])],**look('ma_launch',[('gun',.6,('textures/gun/javelin.png',cs))])))
def attachment():
    g=Glb(); prim,cs=part(g,optics(),MOUNT,0); eye=G((215,8,731))-MOUNT; a=np.linspace(0,2*np.pi,25)[:-1]; r=.0195
    v=np.c_[r*np.cos(a),r*np.sin(a),0*a]; v=np.r_[[[0,0,0]],v]; uv=np.c_[.5+v[:,0]/r/2,.5-v[:,1]/r/2]; i=[(0,k+1,(k+1)%24+1) for k in range(24)]
    lens=g.prim(v,np.tile([0,0,1.],(25,1)),uv,i,1)
    ns=[dict(name='javelin_clu',children=[1,2,3,4],extras=dict(mineassaultRole='root')),dict(name='body',mesh=0),dict(name='sight_eye',extras=dict(mineassaultRole='sight_eye',mineassaultInterface='main'),translation=(eye+[0,0,.0609]).tolist()),dict(name='sight_lens',mesh=1,extras=dict(mineassaultRole='sight_lens',mineassaultInterface='main'),translation=eye.tolist()),dict(name='mount',extras=dict(mineassaultRole='mount'))]
    g.write(P/'ma_launcher_optics/assets/ma_launcher_optics/models/javelin_clu.glb',dict(nodes=ns,meshes=[dict(primitives=[prim]),dict(primitives=[lens])],**look('ma_launcher_optics',[('gun',.6,('textures/gun/att_javelin_clu.png',cs)),('lens',.2,('textures/sketchfab/javelin_clu_2.png',[GLASS]))])))
if __name__=='__main__': gun(); attachment()
