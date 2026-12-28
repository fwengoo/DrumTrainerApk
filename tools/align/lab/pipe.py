import numpy as np, ctypes, subprocess, os
from scipy.io import wavfile
from scipy.signal import stft, savgol_filter, find_peaks
from scipy.ndimage import uniform_filter1d, gaussian_filter1d
SR=22050; FH=128; fh=FH/SR
def load(p):
    sr,x=wavfile.read(p); assert sr==SR; return x.astype(np.float32)/32768
def bands(x):
    f,t,Z=stft(x,SR,nperseg=1024,noverlap=1024-FH); M=np.abs(Z)**2
    out={}
    for nm,(lo,hi) in {'low':(30,150),'mid':(150,1500),'snr':(1500,6000),'hi':(6000,10500)}.items():
        s=(f>=lo)&(f<hi); L=np.log1p(1e4*M[s].sum(0)); out[nm]=np.maximum(0,np.diff(L,prepend=L[0]))
    edges=np.geomspace(60,10000,33); L32=np.zeros((32,M.shape[1]))
    for k in range(32):
        s=(f>=edges[k])&(f<edges[k+1]); L32[k]=np.log1p(1e4*M[s].sum(0)) if s.any() else 0
    return out,L32
def chroma(x,hop=2048):
    f,t,Z=stft(x,SR,nperseg=4096,noverlap=4096-hop); M=np.abs(Z); sel=(f>55)&(f<2000)
    pc=np.round(12*np.log2(f[sel]/440)).astype(int)%12; C=np.zeros((12,M.shape[1]))
    for k in range(12): C[k]=M[sel][pc==k].sum(0)
    C=np.log1p(100*C); C/=np.linalg.norm(C,axis=0,keepdims=True)+1e-9; return C,hop/SR
def compile_c():
    if os.path.exists('pl.so'): return
    open('pl.c','w').write(r'''
#include <stdlib.h>
void dtw(const double*D,int n,int m,int*pi,int*pj,int*len){
 double*C=malloc(sizeof(double)*(n+1)*(m+1)); char*S=malloc((long)(n+1)*(m+1));
 for(long k=0;k<(long)(n+1)*(m+1);k++)C[k]=1e18; C[0]=0;
 for(int i=1;i<=n;i++)for(int j=1;j<=m;j++){
  double d=D[(long)(i-1)*m+j-1];
  double a=C[(long)(i-1)*(m+1)+j-1]+d, b=C[(long)(i-1)*(m+1)+j]+d+0.15, c=C[(long)i*(m+1)+j-1]+d+0.15;
  double best=a;char s=0; if(b<best){best=b;s=1;} if(c<best){best=c;s=2;}
  C[(long)i*(m+1)+j]=best;S[(long)i*(m+1)+j]=s;}
 int i=n,j=m,k=0;
 while(i>0&&j>0){pi[k]=i-1;pj[k]=j-1;k++;char s=S[(long)i*(m+1)+j]; if(s==0){i--;j--;}else if(s==1)i--;else j--;}
 *len=k;free(C);free(S);}
void bdtw(const float*A,const float*B,int d,int n,int m,const int*c,int W,int*out){
 int w=2*W+1; float*C=malloc(sizeof(float)*(long)n*w); char*S=malloc((long)n*w);
 for(long k=0;k<(long)n*w;k++)C[k]=1e9f;
 for(int i=0;i<n;i++){
  for(int q=0;q<w;q++){int j=c[i]-W+q; if(j<0||j>=m)continue;
   float dist=0;for(int k=0;k<d;k++)dist+=A[(long)k*n+i]*B[(long)k*m+j]; dist=1.f-dist;
   float best=1e9f;char s=0;
   if(i==0){best=dist;}
   else{
    int jp=j-1,qp=jp-(c[i-1]-W); if(jp>=0&&qp>=0&&qp<w&&C[(long)(i-1)*w+qp]<best){best=C[(long)(i-1)*w+qp]+dist;s=0;}
    jp=j;qp=jp-(c[i-1]-W); if(qp>=0&&qp<w&&C[(long)(i-1)*w+qp]+dist+0.05f<best){best=C[(long)(i-1)*w+qp]+dist+0.05f;s=1;}
    if(q>0&&C[(long)i*w+q-1]+dist+0.05f<best){best=C[(long)i*w+q-1]+dist+0.05f;s=2;}
   }
   C[(long)i*w+q]=best;S[(long)i*w+q]=s;}
 }
 int i=n-1,q=0;float bb=1e9f;for(int k=0;k<w;k++)if(C[(long)(n-1)*w+k]<bb){bb=C[(long)(n-1)*w+k];q=k;}
 for(int k=0;k<n;k++)out[k]=-1;
 while(i>=0){int j=c[i]-W+q; if(out[i]<0)out[i]=j; char s=S[(long)i*w+q];
  if(i==0)break;
  if(s==0){int jp=j-1;q=jp-(c[i-1]-W);i--;}
  else if(s==1){q=j-(c[i-1]-W);i--;}
  else q--; }
 free(C);free(S);}
''')
    subprocess.run(['gcc','-O3','-shared','-fPIC','-o','pl.so','pl.c'],check=True)
def global_map(xs,xo):
    compile_c(); L=ctypes.CDLL('./pl.so')
    A,h=chroma(xs); B,_=chroma(xo); D=(1-A.T@B).astype(np.float64); n,m=D.shape
    pi=np.zeros(n+m,np.int32); pj=np.zeros(n+m,np.int32); ln=ctypes.c_int()
    L.dtw(D.ctypes.data_as(ctypes.c_void_p),n,m,pi.ctypes.data_as(ctypes.c_void_p),pj.ctypes.data_as(ctypes.c_void_p),ctypes.byref(ln))
    pi=pi[:ln.value][::-1]; pj=pj[:ln.value][::-1]
    us=np.unique(pi*h); uo=np.array([ (pj[pi==round(s/h)]*h).mean() for s in us])
    uo=savgol_filter(uo,41,2)
    # fine band DTW
    bs,L32s=bands(xs); bo,L32o=bands(xo)
    def feat(L):
        L=L[:,::2]; F=np.maximum(0,np.diff(L,axis=1,prepend=L[:,:1])); F=uniform_filter1d(F,3,axis=1); F/=np.linalg.norm(F,axis=0,keepdims=True)+1e-6; return F
    Fa=feat(L32s); Fo=feat(L32o); h2=2*fh; n2=Fa.shape[1]; m2=Fo.shape[1]
    c=np.clip(np.round(np.interp(np.arange(n2)*h2,us,uo)/h2),0,m2-1).astype(np.int32); out=np.zeros(n2,np.int32); W=int(0.35/h2)
    Aa=np.ascontiguousarray(Fa,np.float32); Bb=np.ascontiguousarray(Fo,np.float32)
    L.bdtw(Aa.ctypes.data_as(ctypes.c_void_p),Bb.ctypes.data_as(ctypes.c_void_p),32,n2,m2,c.ctypes.data_as(ctypes.c_void_p),W,out.ctypes.data_as(ctypes.c_void_p))
    fo=savgol_filter(out*h2,9,1); fs=np.arange(n2)*h2
    return (lambda t:np.interp(t,fs,fo)), bs, bo
def refine(mp,bs,bo,dur,win=2.0,hop=1.0,maxlag=0.06,smooth=1.0,iters=2,sel=('low','mid','snr')):
    cur=mp
    eo=sum(bo[b]/bo[b].std() for b in sel); eo=gaussian_filter1d(eo,1.0)
    es_full=sum(bs[b]/bs[b].std() for b in sel)
    info=None
    for it in range(iters):
        sg=np.arange(0,dur+5,0.01); og=cur(sg); og=np.maximum.accumulate(og)
        stimes=np.interp(np.arange(len(eo))*fh,og,sg)
        es=gaussian_filter1d(np.interp(stimes,np.arange(len(es_full))*fh,es_full),1.0)
        ml=int(maxlag/fh); centers=np.arange(win/2,dur-win/2,hop); lag=[];wt=[]
        for c in centers:
            i0=int((c-win/2)/fh); i1=int((c+win/2)/fh); a=eo[i0:i1]; b=es[i0:i1]
            if a.std()<1e-6 or b.std()<1e-6: lag.append(0);wt.append(0);continue
            a=a-a.mean();b=b-b.mean(); cc=[]
            for k in range(-ml,ml+1):
                cc.append(np.dot(a[k:],b[:len(b)-k]) if k>=0 else np.dot(a[:k],b[-k:]))
            cc=np.array(cc)/(np.linalg.norm(a)*np.linalg.norm(b)+1e-9); j=cc.argmax(); d=0
            if 0<j<len(cc)-1:
                y0,y1,y2=cc[j-1],cc[j],cc[j+1]; den=y0-2*y1+y2; d=0.5*(y0-y2)/den if den!=0 else 0
            lag.append((j-ml+d)*fh); wt.append(max(cc[j],0))
        lag=np.array(lag);wt=np.array(wt); sm=gaussian_filter1d(lag*wt,smooth/hop)/(gaussian_filter1d(wt,smooth/hop)+1e-9)
        prev=cur; cur=(lambda s,prev=prev,sm=sm,centers=centers:(lambda o:o+np.interp(o,centers,sm))(prev(s)))
    return cur
