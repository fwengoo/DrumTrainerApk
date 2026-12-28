exec(open('run2.py').read().split("for kw,name in")[0])
mp=refine(base,win=2.0,smooth=1.0,iters=2); RES.append(metric(mp,'v3k = 2s win, 2 it (chosen)'))
# ---- v4: per-note snapping to real hits (kick->low peaks, snare->snr peaks, others keep mapped time)
def peaks(env,thr_pct=75):
    p,_=find_peaks(env,height=np.percentile(env,thr_pct),distance=int(0.03/fh)); return p*fh
PK={'low':peaks(BO['low']),'snr':peaks(BO['snr'])}
def snap_times(times,bk,maxd=0.035):
    m=mp(times); out=m.copy(); moved=0
    for i,s in enumerate(m):
        j=np.searchsorted(PK[bk],s); c=PK[bk][max(0,j-1):j+1]
        if len(c)==0: continue
        k=c[np.argmin(abs(c-s))]
        if abs(k-s)<=maxd: out[i]=k; moved+=1
    return out,moved
for maxd in (0.02,0.035,0.05):
    ko,mk=snap_times(KICK,'low',maxd); so,ms=snap_times(SNARE,'snr',maxd)
    d=np.r_[ko-mp(KICK),so-mp(SNARE)]*1000
    print('snap<=%dms: kick moved %d/%d snare %d/%d  mean shift %.1f ms, std %.1f'%(maxd*1000,mk,len(KICK),ms,len(SNARE),d[d!=0].mean() if (d!=0).any() else 0,d[d!=0].std() if (d!=0).any() else 0))
