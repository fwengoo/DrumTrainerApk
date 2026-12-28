import sys; sys.path.insert(0,'.')
from pernote import *
def emissions(es,eo,times,lanes,base,half=0.06,maxd=0.08):
    n=int(2*half/fh)+1; md=int(maxd/fh); L=len(eo['low']); E=np.zeros((len(times),2*md+1)); ok=np.zeros(len(times),bool)
    for q,(t,ln) in enumerate(zip(times,lanes)):
        b=LANEB[ln]; i_s=int(round((t-half)/fh)); o=base(t); i_o=int(round((o-half)/fh))
        if i_s<0 or i_o-md<0 or i_o+md+n>L: continue
        a=np.concatenate([es[x][i_s:i_s+n] for x in b]); a=a-a.mean(); na=np.linalg.norm(a)
        if na<1e-6: continue
        big=np.stack([eo[x][i_o-md:i_o+md+n] for x in b],0)
        for k in range(2*md+1):
            v=big[:,k:k+n].ravel(); v=v-v.mean(); E[q,k]=np.dot(a,v)/(na*np.linalg.norm(v)+1e-9)
        ok[q]=True
    return E,ok,md
def note_dp(mp,bs,bo,times,glist,lam=0.5,sig0=0.010,sigg=0.05,mu=0.05,half=0.06,maxd=0.08,passes=2,maxd2=0.05,sm_win=1.5,verbose=False):
    lanes=[lane_of(int(g)) for g in glist]; keep=[i for i,l in enumerate(lanes) if l]
    es,eo=prep(bs,bo); T=np.array(times)[keep]; LN=[lanes[i] for i in keep]; W=np.array([LANEW[l] for l in LN])
    # group simultaneous notes
    order=np.argsort(T,kind='stable'); groups=[]; i=0
    while i<len(order):
        j=i
        while j+1<len(order) and T[order[j+1]]-T[order[i]]<=0.008: j+=1
        groups.append(order[i:j+1]); i=j+1
    base=mp
    for ps in range(passes):
        E,ok,md=emissions(es,eo,T,LN,base,half=half,maxd=maxd if ps==0 else maxd2)
        K=2*md+1; dl=(np.arange(K)-md)*fh
        GE=np.zeros((len(groups),K)); GT=np.zeros(len(groups))
        for gi,g in enumerate(groups):
            w=np.array([W[k]*ok[k] for k in g]); GT[gi]=T[g].mean()
            GE[gi]=(E[g]*w[:,None]).sum(0)/w.sum() if w.sum()>0 else 0
        # emission as score: max cc relative, flat where unreliable
        V=np.zeros_like(GE); Bk=np.zeros(GE.shape,int); V[0]=GE[0]-mu*(dl/0.05)**2
        for gi in range(1,len(groups)):
            gap=GT[gi]-GT[gi-1]; sg=sig0+sigg*min(gap,0.5)
            pen=lam*((dl[:,None]-dl[None,:])/sg)**2          # [to,from]
            tot=V[gi-1][None,:]-pen; Bk[gi]=tot.argmax(1); V[gi]=tot.max(1)+GE[gi]-mu*(dl/0.05)**2
        path=np.zeros(len(groups),int); path[-1]=V[-1].argmax()
        for gi in range(len(groups)-1,0,-1): path[gi-1]=Bk[gi][path[gi]]
        d=np.zeros(len(groups))
        for gi in range(len(groups)):
            j=path[gi]; dd=0.0
            if 0<j<K-1:
                y0,y1,y2=GE[gi][j-1],GE[gi][j],GE[gi][j+1]; den=y0-2*y1+y2; dd=0.5*(y0-y2)/den if den<0 else 0
            d[gi]=dl[j]+np.clip(dd,-1,1)*fh
        conf=np.array([GE[gi][path[gi]] for gi in range(len(groups))])
        # new base: smooth of group offsets
        offs=base(GT)+d-GT
        w=np.clip(conf,0,1)**2
        sf=smooth_offsets(GT,offs,w,win=sm_win); gs=np.arange(0,max(T)+30,0.05); so=sf(gs)
        if ps<passes-1: base=(lambda s,so=so,gs=gs:s+np.interp(s,gs,so))
        if verbose: print('pass',ps,'conf median %.2f'%np.median(conf),'delta std %.1f ms'%(d.std()*1000))
    final=np.zeros(len(T)); cn=np.zeros(len(T))
    for gi,g in enumerate(groups):
        for k in g: final[k]=base(T[k])+d[gi]; cn[k]=conf[gi]
    res=np.full(len(times),np.nan); res[keep]=final; cf=np.zeros(len(times)); cf[keep]=cn
    bo_=np.full(len(times),np.nan); bo_[keep]=base(T)
    return res,cf,base,bo_
