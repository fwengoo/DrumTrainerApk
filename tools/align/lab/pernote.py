import sys; sys.path.insert(0,'.')
from pipe import *
LANEB={'kick':['low'],'snare':['snr','mid'],'hat':['hi','snr'],'tom':['mid','low'],'cym':['hi','snr']}
LANEW={'kick':1.0,'snare':1.0,'tom':0.7,'hat':0.4,'cym':0.4}
def lane_of(g):
    if g in (35,36): return 'kick'
    if g in (37,38,39,40): return 'snare'
    if g in (42,46,22,26,44): return 'hat'
    if g in (48,50,45,47,41,43): return 'tom'
    if g in (49,52,55,57,51,53,59): return 'cym'
def prep(bs,bo):
    es={b:gaussian_filter1d(bs[b]/bs[b].std(),1.0) for b in bs}; eo={b:gaussian_filter1d(bo[b]/bo[b].std(),1.0) for b in bo}
    return es,eo
def measure(es,eo,times,lanes,base,half=0.06,maxd=0.09,lam=0.15):
    """per-note offset (orig minus base(t)) by local patch cross-correlation of synth vs orig band envelopes"""
    n=int(2*half/fh)+1; md=int(maxd/fh); L=len(eo['low']); out=[]
    for t,ln in zip(times,lanes):
        b=LANEB[ln]; i_s=int(round((t-half)/fh)); o=base(t); i_o=int(round((o-half)/fh))
        if i_s<0 or i_o-md<0 or i_o+md+n>L: out.append((np.nan,0,0));continue
        a=np.concatenate([es[x][i_s:i_s+n] for x in b]); a=a-a.mean(); na=np.linalg.norm(a)
        if na<1e-6: out.append((np.nan,0,0));continue
        big=np.stack([eo[x][i_o-md:i_o+md+n] for x in b],0)       # bands x (n+2md)
        cc=np.empty(2*md+1)
        for k in range(2*md+1):
            v=big[:,k:k+n].ravel(); v=v-v.mean(); cc[k]=np.dot(a,v)/(na*np.linalg.norm(v)+1e-9)
        sc=cc-lam*((np.arange(-md,md+1)*fh/maxd)**2); j=sc.argmax(); d=0.0
        if 0<j<len(sc)-1:
            y0,y1,y2=sc[j-1],sc[j],sc[j+1]; den=y0-2*y1+y2; d=0.5*(y0-y2)/den if den!=0 else 0
        # sharpness: how much better than the best peak > 25ms away
        far=np.abs(np.arange(2*md+1)-j)*fh>0.025
        sharp=cc[j]-(cc[far].max() if far.any() else 0)
        out.append(((j-md+d)*fh,cc[j],sharp))
    return np.array(out)
def smooth_offsets(t,off,w,win=1.5):
    """robust local-linear fit of per-note offset vs time, tricube weights; returns function"""
    ok=~np.isnan(off)&(w>0); tt=t[ok]; oo=off[ok]; ww=w[ok]
    def f(q):
        q=np.atleast_1d(q); r=np.zeros_like(q,dtype=float)
        for i,x in enumerate(q):
            d=np.abs(tt-x)/win; m=d<1
            if m.sum()<4: r[i]=np.interp(x,tt,oo) if len(tt) else 0; continue
            k=(1-d[m]**3)**3*ww[m]; X=np.c_[np.ones(m.sum()),tt[m]-x]; 
            # one pass of robust (huber-ish) reweighting
            for _ in range(2):
                A=X*k[:,None]; beta=np.linalg.lstsq(A.T@X+1e-9*np.eye(2),A.T@oo[m],rcond=None)[0]
                res=oo[m]-X@beta; s=1.4826*np.median(np.abs(res))+1e-4; k=k*(1/(1+(res/(2.5*s))**2))
            r[i]=beta[0]
        return r
    return f
def note_pipeline(mp,bs,bo,times,glist,iters=3,verbose=False):
    lanes=[lane_of(int(g)) for g in glist]; keep=[i for i,l in enumerate(lanes) if l]
    es,eo=prep(bs,bo)
    T=np.array(times)[keep]; LN=[lanes[i] for i in keep]; W0=np.array([LANEW[l] for l in LN])
    base=mp; st=[]
    for it in range(iters):
        md=0.09 if it==0 else 0.06
        M=measure(es,eo,T,LN,base,maxd=md)
        d,cc,sh=M[:,0],M[:,1],M[:,2]
        rel=(cc>=0.45)&(sh>=0.08)&~np.isnan(d)
        off=np.where(rel,base(T)+d-T,np.nan)             # absolute offset orig-synth at notes
        w=np.where(rel,W0*np.clip(cc,0,1),0)
        sf=smooth_offsets(T,off,w)
        gs=np.arange(0,max(T)+30,0.05); so=sf(gs)
        prev=base; base=(lambda s,so=so,gs=gs:s+np.interp(s,gs,so))
        st.append((rel.mean(),np.nanstd(d[rel])*1000 if rel.any() else 0))
        if verbose: print('iter',it,'reliable %.0f%%'%(100*rel.mean()),'delta std %.1f ms'%st[-1][1])
    # final per-note: reliable -> own measurement relative to final base; group simultaneous hits
    M=measure(es,eo,T,LN,base,maxd=0.05)
    d,cc,sh=M[:,0],M[:,1],M[:,2]; rel=(cc>=0.45)&(sh>=0.08)&~np.isnan(d)
    final=base(T)+np.where(rel,d,0.0)
    # group simultaneous notes (same synth time +-8ms): weighted median of their deltas
    order=np.argsort(T); i=0; fin=final.copy(); dd=np.where(rel,d,0.0)
    while i<len(order):
        j=i
        while j+1<len(order) and T[order[j+1]]-T[order[i]]<=0.008: j+=1
        g=order[i:j+1]
        if len(g)>1:
            wts=np.array([W0[k]*(cc[k] if rel[k] else 0.0) for k in g])
            if wts.sum()>0:
                srt=np.argsort(dd[g]); cum=np.cumsum(wts[srt])/wts.sum(); med=dd[g][srt][np.searchsorted(cum,0.5)]
                for k in g: fin[k]=base(T[k])+med
        i=j+1
    res=np.full(len(times),np.nan); res[keep]=fin
    relf=np.zeros(len(times),bool); relf[keep]=rel
    return res,relf,base
