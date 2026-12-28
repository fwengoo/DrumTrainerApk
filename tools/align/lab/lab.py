import numpy as np, ctypes, subprocess, json, sys
from scipy.io import wavfile
from scipy.signal import stft, savgol_filter, find_peaks
from scipy.ndimage import uniform_filter1d, gaussian_filter1d, median_filter

def load(p):
    sr,x=wavfile.read(p); return sr,x.astype(np.float32)/32768
SR,SYN=load('a.wav'); _,ORG=load('o.wav')
NT=np.load('mid.npy'); KICK=NT[np.isin(NT[:,1],[35,36]),0]; SNARE=NT[np.isin(NT[:,1],[37,38,39,40]),0]; ALLN=NT[:,0]

# ---------- band onset envelopes at fine hop ----------
FH=128
def bands(x, hop=FH):
    f,t,Z=stft(x,SR,nperseg=1024,noverlap=1024-hop); M=np.abs(Z)**2
    def band(lo,hi):
        s=(f>=lo)&(f<hi); L=np.log1p(1e4*M[s].sum(0)); return np.maximum(0,np.diff(L,prepend=L[0]))
    return {'low':band(30,150),'mid':band(150,1500),'snr':band(1500,6000),'hi':band(6000,10500)}, hop/SR
BS,fh=bands(SYN); BO,_=bands(ORG)

# ---------- metric: per-8s-window best lag of orig band flux at mapped note times ----------
def metric(mp, name, verbose=False):
    rows=[]
    for tag,times,bk in (('kick',KICK,'low'),('snare',SNARE,'snr')):
        fl=BO[bk]; m=mp(times); lags=np.arange(-0.1,0.1001,0.002); ds=[]
        for a in np.arange(104,316,8):
            sel=(times>=a)&(times<a+8)
            if sel.sum()<5: continue
            v=np.array([fl[np.clip(((m[sel]+l)/fh).astype(int),0,len(fl)-1)].mean() for l in lags])
            v=np.convolve(v,np.ones(5)/5,'same'); ds.append(lags[v.argmax()]*1000)
        rows.append(np.array(ds))
    d=np.concatenate(rows); med=np.median(d)
    r=dict(name=name,med=med,mad=np.median(abs(d-med)),w20=100*np.mean(abs(d-med)<=20),w40=100*np.mean(abs(d-med)<=40),worst=np.max(abs(d-med)),n=len(d),
           kick_med=np.median(rows[0]),snare_med=np.median(rows[1]))
    print('%-34s med %+5.0f  MAD %4.0f  within20 %3.0f%%  within40 %3.0f%%  worst %4.0f ms  (kick %+.0f snare %+.0f)'%(name,r['med'],r['mad'],r['w20'],r['w40'],r['worst'],r['kick_med'],r['snare_med']))
    return r
