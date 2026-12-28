import sys; sys.path.insert(0,'.')
from pl2 import *
from vit import *
from pernote import prep, LANEB, LANEW, lane_of
def run_vit(S,lags,lam=0.6,dmax=0.1):
    K=S.shape[1]; dm=int(dmax/H2); nw=S.shape[0]; V=np.zeros_like(S); B=np.zeros(S.shape,int); V[0]=S[0]
    pen=lam*((np.arange(-dm,dm+1)*H2/0.04)**2)
    for t in range(1,nw):
        best=np.full(K,-1e9); arg=np.zeros(K,int)
        for j,dd in enumerate(range(-dm,dm+1)):
            src=np.arange(K)-dd; ok=(src>=0)&(src<K); cand=np.full(K,-1e9); cand[ok]=V[t-1][src[ok]]-pen[j]
            upd=cand>best; best=np.where(upd,cand,best); arg=np.where(upd,np.clip(np.arange(K)-dd,0,K-1),arg)
        V[t]=best+S[t]; B[t]=arg
    path=np.zeros(nw,int); path[-1]=V[-1].argmax()
    for t in range(nw-1,0,-1): path[t-1]=B[t][path[t]]
    return lags[path]*H2
def note_S(bs,bo,T,lanes,starts,nf,lags):
    es,eo=prep(bs,bo); half=0.06; n=int(2*half/fh)+1; L=len(eo['low']); S=np.zeros((len(starts),len(lags)))
    for wi,s0 in enumerate(starts):
        t0=s0*H2; t1=(s0+nf)*H2; idx=[i for i in range(len(T)) if t0<=T[i]<t1]
        if not idx: continue
        wsum=0
        for i in idx:
            b=LANEB[lanes[i]]; w=LANEW[lanes[i]]; i_s=int(round((T[i]-half)/fh))
            a=np.concatenate([es[x][i_s:i_s+n] for x in b]); a=a-a.mean(); na=np.linalg.norm(a)
            if na<1e-6: continue
            wsum+=w
            for k,l in enumerate(lags):
                io=i_s+int(round(l*H2/fh))
                if io<0 or io+n>L: continue
                v=np.concatenate([eo[x][io:io+n] for x in b]); v=v-v.mean(); S[wi,k]+=w*np.dot(a,v)/(na*np.linalg.norm(v)+1e-9)
        if wsum>0: S[wi]/=wsum
    return S
def track(xs,xo,T,lanes,alpha,center=0.0,maxlag=2.0,win=4.0,hop=1.0):
    bs,Ls=bands(xs); bo,Lo=bands(xo)
    F=lambda L:np.maximum(0,np.diff(L[:,::2],axis=1,prepend=L[:,:1]))
    c,off,S,lags=viterbi_offset(F(Ls),F(Lo),win=win,hop=hop,maxlag=maxlag,center=center)   # also runs plain viterbi
    nf=int(win/H2); hf=int(hop/H2); starts=np.arange(0,F(Ls).shape[1]-nf,hf)
    if alpha>0:
        Sn=note_S(bs,bo,T,lanes,starts,nf,lags); S2=S+alpha*Sn
    else: S2=S
    off2=run_vit(S2,lags)
    return c,off2
if __name__=='__main__':
    xs=load('a.wav'); xo=load('o.wav'); y=load('yr22.wav'); NT=np.load('mid.npy'); T=NT[:,0]; lanes=[lane_of(int(g)) for g in NT[:,1]]
    from gtj import make_D, SRH
    n44=len(np.fromfile('org44.raw',dtype='<i2'))//2; D2=make_D(n44,6)
    for alpha in (0,1,2,4):
        cx,ox=track(xs,xo,T,lanes,alpha); cy,oy=track(xs,y,T,lanes,alpha)
        sel=(cx>100)&(cx<320)
        exp=np.array([ox[i]+np.interp(cx[i]+ox[i],np.arange(len(D2))/SRH,D2) for i in range(len(cx))])
        e=(oy-exp)[sel]*1000
        print('alpha',alpha,'x track at 102/200/300: %+.2f %+.2f %+.2f'%tuple(ox[np.argmin(abs(cx-t))] for t in (102,200,300)),'| y-vs-expected in drum region: median %+.0f ms, within 60ms %.0f%%, max %.0f'%(np.median(e),100*(abs(e)<60).mean(),abs(e).max()))
