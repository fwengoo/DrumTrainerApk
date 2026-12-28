import sys; sys.path.insert(0,'.')
from gt import *
from pl2 import *
from dp import *
xs=load('a.wav'); NT=np.load('mid.npy'); T=NT[:,0]; G=NT[:,1]; xo=load('o.wav')
mode=sys.argv[1]
def rep(nm,e):
    e=e*1000; e=e[~np.isnan(e)]
    print('%-26s std %5.1f  <=5ms %3.0f%% <=10ms %3.0f%% <=20ms %3.0f%% p95 %4.0f max %4.0f'%(nm,e.std(),100*(abs(e)<=5).mean(),100*(abs(e)<=10).mean(),100*(abs(e)<=20).mean(),np.percentile(abs(e),95),abs(e).max()))
rng=np.random.default_rng(11)
if mode=='clean': src=xs
else: src=xo
D=make_D(len(src)); y=warp_audio(src,D)
mp,bs,bo,S=global_v(xs,y); mp2=refine(mp,bs,bo,len(xs)/SR)
if mode!='clean':
    mpx,bsx,box,_=global_v(xs,xo); mpx2=refine(mpx,bsx,box,len(xs)/SR)

c=dict(lam=0.0,maxd2=0.05)
r,cf,_,rb=note_dp(mp2,bs,bo,T,G,**c)
if mode=='clean': ref=truth_times(T,D); rxx=None
else:
    rx,cfx,_,rbx=note_dp(mpx2,bsx,box,T,G,**c); ref=truth_times(rx,D)
for th in (0,0.3,0.45,0.6,0.75):
    use=np.where(cf>=th,r,rb)
    rep('conf>=%.2f own, else base'%th,use-ref)
    m=cf>=th; print('    own-delta notes: %.0f%%'%(100*m.mean()))
