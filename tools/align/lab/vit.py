import sys; sys.path.insert(0,'.')
from pipe import *
from scipy.signal import fftconvolve
H2=2*fh   # 11.6 ms
def flux32(x):
    bs,L32=bands(x); L=L32[:,::2]; F=np.maximum(0,np.diff(L,axis=1,prepend=L[:,:1])); return F
def viterbi_offset(Fs,Fo,win=4.0,hop=1.0,maxlag=2.5,center=0.0,lam=0.6,dmax=0.1):
    nf=int(win/H2); hf=int(hop/H2); ml=int(maxlag/H2); c0=int(round(center/H2))
    n=Fs.shape[1]; m=Fo.shape[1]; starts=np.arange(0,n-nf,hf); lags=np.arange(-ml,ml+1)+c0
    S=np.zeros((len(starts),len(lags)))
    Eo=np.concatenate([[0],np.cumsum((Fo**2).sum(0))])
    for wi,s0 in enumerate(starts):
        a=Fs[:,s0:s0+nf]; na=np.sqrt((a**2).sum())
        if na<1e-6: continue
        lo=s0+lags[0]; hi=s0+lags[-1]+nf
        seg=np.zeros((32,hi-lo)); a0=max(lo,0); a1=min(hi,m); 
        if a1>a0: seg[:,a0-lo:a1-lo]=Fo[:,a0:a1]
        cc=sum(np.correlate(seg[k],a[k],mode='valid') for k in range(32)) if False else None
        cc=np.zeros(len(lags))
        for k in range(32): cc+=fftconvolve(seg[k],a[k][::-1],mode='valid')
        # energy of orig at each lag
        idx=np.clip(np.arange(len(lags))+lo,0,m); 
        E=np.array([Eo[min(max(s0+l+nf,0),m)]-Eo[min(max(s0+l,0),m)] for l in lags])
        S[wi]=cc/(na*np.sqrt(E)+1e-9)
    # viterbi: maximize sum S - lam*(dlag/dmax_frames)^2
    K=len(lags); dm=int(dmax/H2); V=np.zeros_like(S); B=np.zeros(S.shape,int); V[0]=S[0]
    pen=lam*((np.arange(-dm,dm+1)*H2/0.04)**2)
    for t in range(1,len(starts)):
        best=np.full(K,-1e9); arg=np.zeros(K,int)
        for j,dd in enumerate(range(-dm,dm+1)):
            src=np.arange(K)-dd; ok=(src>=0)&(src<K)
            cand=np.full(K,-1e9); cand[ok]=V[t-1][src[ok]]-pen[j]
            upd=cand>best; best[upd]=cand[upd]; arg[upd]=src[ok][upd[ok]] if False else 0
            arg=np.where(upd,np.clip(np.arange(K)-dd,0,K-1),arg)
        V[t]=best+S[t]; B[t]=arg
    path=np.zeros(len(starts),int); path[-1]=V[-1].argmax()
    for t in range(len(starts)-1,0,-1): path[t-1]=B[t][path[t]]
    centers=(starts+nf/2)*H2; off=lags[path]*H2
    return centers,off,S,lags
if __name__=='__main__':
    xs=load('a.wav'); xo=load('o.wav')
    Fs=flux32(xs); Fo=flux32(xo)
    c,off,S,lags=viterbi_offset(Fs,Fo)
    for t in range(10,350,20):
        i=np.argmin(abs(c-t)); print(t,'offset %+.3f  score %.2f'%(off[i],S[i,np.argmin(abs(lags*H2-off[i]))]))
