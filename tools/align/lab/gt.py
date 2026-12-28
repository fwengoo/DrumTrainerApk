import sys; sys.path.insert(0,'.')
from pernote import *
from scipy.ndimage import map_coordinates
rng=np.random.default_rng(7)
def make_D(n,sd=0.012,corr=0.08,drift=True):
    j=gaussian_filter1d(rng.standard_normal(n),corr*SR/2); j=j/j.std()*sd
    u=np.arange(n)/SR
    d=0.25*np.sin(2*np.pi*u/170)+0.35 if drift else 0
    return d+j
def warp_audio(x,D):
    n=len(x); u=np.arange(n)
    src=u-D*SR
    return map_coordinates(x,[src],order=3,mode='constant',cval=0.0).astype(np.float32)
def truth_times(t,D):
    u=np.array(t,float)
    for _ in range(8): u=t+np.interp(u,np.arange(len(D))/SR,D)
    return u
if __name__=='__main__':
    which=sys.argv[1]
    xs=load('a.wav'); NT=np.load('mid.npy'); T=NT[:,0]
    xo=xs if which=='clean' else load('o.wav')
    D=make_D(len(xo)); y=warp_audio(xo,D); y[:int(0.5*SR)]*=1.0
    mp,bs,bo=global_map(xs,y); dur=len(xs)/SR; mp2=refine(mp,bs,bo,dur)
    _,bs0,_=global_map(xs,xs[:SR*5]) if False else (None,None,None)
    res,rel,base=note_pipeline(mp2,bs,bo,T,NT[:,1])
    tru=truth_times(T,D)
    if which=='clean':
        for nm,est in (('global map only',mp2(T)),('per-note',res)):
            e=(est-tru)*1000; ok=~np.isnan(e); e=e[ok]
            print('%-16s err mean %+.1f std %.1f  |e|<=10ms %.0f%%  <=20ms %.0f%%  p95 %.0f ms  max %.0f'%(nm,e.mean(),e.std(),100*(abs(e)<=10).mean(),100*(abs(e)<=20).mean(),np.percentile(abs(e),95),abs(e).max()))
    else:
        np.save('gt_real_y.npy',np.c_[T,res,mp2(T),D[np.clip((T*SR).astype(int),0,len(D)-1)]])
        # compare with estimates on the unwarped original
        x0=np.load('note_times.npy')[:,1]; ju=(truth_times(T,D)-T)
        # expected y-time of note = est_x + D(est_x)
        exp=x0+np.interp(x0,np.arange(len(D))/SR,D)
        for nm,est in (('global map only',mp2(T)),('per-note',res)):
            e=(est-exp)*1000; ok=~np.isnan(e)&~np.isnan(x0); e=e[ok]
            print('%-16s repeat-err mean %+.1f std %.1f |e|<=10ms %.0f%% <=20ms %.0f%% p95 %.0f max %.0f'%(nm,e.mean(),e.std(),100*(abs(e)<=10).mean(),100*(abs(e)<=20).mean(),np.percentile(abs(e),95),abs(e).max()))
