exec(open('run1.py').read())
fs=F[:,0]; base=lambda t:np.interp(t,fs,fo)
def refine(mp, win=3.0, hop=1.0, maxlag=0.06, bandsel=('low','mid','snr'), smooth=2.0, iters=1, weights=None):
    cur=mp
    tt=np.arange(0,len(BS['low']))*fh
    for it in range(iters):
        # synth time grid -> orig time ; build inverse (orig time -> synth time)
        sg=np.arange(0,356,0.01); og=cur(sg)
        inv=lambda tau:np.interp(tau,og,sg)
        ocount=len(BO['low'])
        otimes=np.arange(ocount)*fh
        stimes=inv(otimes)
        env_o=sum(BO[b]/BO[b].std() for b in bandsel)
        env_s_full=sum(BS[b]/BS[b].std() for b in bandsel)
        env_s=np.interp(stimes,np.arange(len(env_s_full))*fh,env_s_full)
        env_o=gaussian_filter1d(env_o,1.0); env_s=gaussian_filter1d(env_s,1.0)
        ml=int(maxlag/fh); centers=np.arange(win/2,355.6-win/2,hop); lag=[]; wt=[]
        for c in centers:
            i0=int((c-win/2)/fh); i1=int((c+win/2)/fh)
            a=env_o[i0:i1]; b=env_s[i0:i1]
            if a.std()<1e-6 or b.std()<1e-6: lag.append(0);wt.append(0);continue
            a=a-a.mean();b=b-b.mean(); cc=[]
            for k in range(-ml,ml+1):
                if k>=0: cc.append(np.dot(a[k:],b[:len(b)-k]))
                else: cc.append(np.dot(a[:k],b[-k:]))
            cc=np.array(cc)/(np.linalg.norm(a)*np.linalg.norm(b)+1e-9); j=cc.argmax()
            d=0
            if 0<j<len(cc)-1:
                y0,y1,y2=cc[j-1],cc[j],cc[j+1]; den=(y0-2*y1+y2); d=0.5*(y0-y2)/den if den!=0 else 0
            lag.append((j-ml+d)*fh); wt.append(max(cc[j],0))   # lag of orig relative to warped synth: positive -> orig later
        lag=np.array(lag); wt=np.array(wt)
        # confidence-weighted smoothing
        num=gaussian_filter1d(lag*wt,smooth/hop); den=gaussian_filter1d(wt,smooth/hop)+1e-9; sm=num/den
        # correction in orig-time => apply to map: new_map(s)=cur(s)+corr(cur(s))
        corr=lambda tau,sm=sm,centers=centers:np.interp(tau,centers,sm)
        prev=cur
        cur=(lambda s,prev=prev,corr=corr:(lambda o:o+corr(o))(prev(s)))
    return cur
for kw,name in [(dict(),'v3 + local xcorr 3s'),(dict(win=2.0,smooth=1.0),'v3b 2s win'),(dict(iters=2),'v3c 2 iterations'),(dict(win=4.0,smooth=2.0,iters=2),'v3d 4s win, 2 it')]:
    mp=refine(base,**kw); RES.append(metric(mp,name))
