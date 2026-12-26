"""Motions `ma_motions_rpg:tube_clip_tactical` (load_start, unload) from tube_tactical: launch tube clips on from the right,
left hand under it.

python3 tools/tube_clip_motion.py"""
import json, pathlib, struct
import numpy as np
P=pathlib.Path(__file__).resolve().parents[1]/'content/packs/ma_motions_rpg'; M,D=P/'assets/ma_motions_rpg/models/motions',P/'mineassault/ma_motions_rpg/motions'
# time -> round offset from its seat (+X right, -Z nose); shown window; hand: time -> weight on the round's grab point (load_socket)
CLIPS=dict(load_start=(((0,(.3,-.6,.1)),(.9,(.3,-.6,.1)),(1.35,(.19,-.05,.02)),(1.6,(.16,0,0)),(1.95,(.05,0,0)),(2.1,(0,0,0))),(.88,9),((.6,0),(.9,1),(2.35,1),(2.7,0))),
           unload=(((0,(0,0,0)),(.75,(0,0,0)),(.9,(.05,0,0)),(1.3,(.16,0,0)),(1.5,(.19,-.05,.02)),(1.95,(.3,-.6,.1))),(-1,1.93),((.3,0),(.65,1),(1.95,1),(2.4,0))))
def ease(keys,t):
    k=np.array([a for a,_ in keys],float); v=np.array([np.atleast_1d(b) for _,b in keys],float); i=np.clip(np.searchsorted(k,t,'right')-1,0,len(k)-2); u=np.clip((t-k[i])/(k[i+1]-k[i]),0,1); u=(u*u*(3-2*u))[:,None]; return v[i]*(1-u)+v[i+1]*u
for name,(path,show,hold) in CLIPS.items():
    b=(M/f'tube_tactical/{name}.glb').read_bytes(); n=struct.unpack('<I',b[12:16])[0]; g=json.loads(b[20:20+n]); B=bytearray(b[28+n:]); names=[x.get('name') for x in g['nodes']]
    def view(k):
        a=g['accessors'][k]; v=g['bufferViews'][a['bufferView']]; c={'SCALAR':1,'VEC3':3,'VEC4':4}[a['type']]; return np.frombuffer(B,'<f4',a['count']*c,v.get('byteOffset',0)+a.get('byteOffset',0)).reshape(-1,c)
    an=g['animations'][0]; ch={(names[c['target']['node']],c['target']['path']):an['samplers'][c['sampler']] for c in an['channels']}
    outs=[s['output'] for s in an['samplers']]; edit=('motion_round','translation'),('motion_round','scale'),('motion_hand_left','translation'); assert all(outs.count(ch[e]['output'])==1 for e in edit)
    socket=np.array(g['nodes'][names.index('contact_load_socket')]['translation']); s=ch[edit[0]]; t=view(s['input'])[:,0]; r=ease(path,t); view(s['output'])[:]=r
    s=ch[edit[1]]; t=view(s['input'])[:,0]; view(s['output'])[:]=((t>=show[0])&(t<=show[1]))[:,None]
    s=ch[edit[2]]; t=view(s['input'])[:,0]; w=ease(hold,t); o=view(s['output']); o[:]=o*(1-w)+(socket+ease(path,t))*w
    for e in edit:
        a=g['accessors'][ch[e]['output']]; v=view(ch[e]['output'])
        if 'min' in a: a['min'],a['max']=v.min(0).tolist(),v.max(0).tolist()
    j=json.dumps(g,separators=(',',':')).encode(); j+=b' '*(-len(j)%4); q=M/f'tube_clip_tactical/{name}.glb'; q.parent.mkdir(exist_ok=True); q.write_bytes(struct.pack('<4sIIII',b'glTF',2,28+len(j)+len(B),len(j),0x4E4F534A)+j+struct.pack('<II',len(B),0x004E4942)+B)
    d=(D/f'tube_tactical/{name}.json').read_text().replace('tube_tactical','tube_clip_tactical'); q=D/f'tube_clip_tactical/{name}.json'; q.parent.mkdir(exist_ok=True); q.write_text(d)
