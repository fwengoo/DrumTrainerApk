import numpy as np, subprocess, sys
from scipy.ndimage import map_coordinates, gaussian_filter1d
SRH=44100
def rawload(p): return np.fromfile(p,dtype='<i2').reshape(-1,2).astype(np.float32)
def make_D(n,seed,sd=0.012,corr=0.08):
    rng=np.random.default_rng(seed); j=gaussian_filter1d(rng.standard_normal(n),corr*SRH/2); j=j/j.std()*sd
    u=np.arange(n)/SRH; return 0.25*np.sin(2*np.pi*u/170)+0.35+j
def warp(x,D):
    src=np.arange(len(x))-D*SRH
    return np.stack([map_coordinates(x[:,c],[src],order=3,mode='constant',cval=0.0) for c in (0,1)],1)
def truth(t,D):
    u=np.array(t,float)
    for _ in range(8): u=t+np.interp(u,np.arange(len(D))/SRH,D)
    return u
def run(ref,org,out):
    r=subprocess.run(['java','-cp','/tmp/jc','AlignTest',ref,org,'notes.csv',out],capture_output=True,text=True); print(r.stderr.replace('Picked up','').split('\n')[-2] if r.stderr else '')
def rep(nm,e):
    e=e*1000; e=e[~np.isnan(e)]
    print('%-30s std %5.1f  <=5ms %3.0f%% <=10ms %3.0f%% <=20ms %3.0f%% p95 %4.0f max %4.0f'%(nm,e.std(),100*(abs(e)<=5).mean(),100*(abs(e)<=10).mean(),100*(abs(e)<=20).mean(),np.percentile(abs(e),95),abs(e).max()))
if __name__=='__main__':
    syn=rawload('syn44.raw'); org=rawload('org44.raw'); T=np.loadtxt('notes.csv',delimiter=',')[:,0]
    seed=int(sys.argv[1]) if len(sys.argv)>1 else 5
    # clean: synth warped by D
    D=make_D(len(syn),seed); y=warp(syn,D); np.clip(y,-32768,32767).astype('<i2').tofile('y_clean.raw')
    run('syn44.raw','y_clean.raw','out_clean.csv'); J=np.loadtxt('out_clean.csv',delimiter=','); rep('clean (known truth)',J[:,1]-truth(T,D))
    # real: orig warped by D2 ; reference = run on unwarped orig
    D2=make_D(len(org),seed+1); y=warp(org,D2); np.clip(y,-32768,32767).astype('<i2').tofile('y_real.raw')
    run('syn44.raw','y_real.raw','out_realy.csv'); Jy=np.loadtxt('out_realy.csv',delimiter=','); Jx=np.loadtxt('out_real.csv',delimiter=',')
    rep('real mp3 vs warped copy',Jy[:,1]-truth(Jx[:,1],D2))
