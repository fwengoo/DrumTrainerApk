import sys; sys.path.insert(0,'.')
from pernote import *
from vit import viterbi_offset, H2
def global_v(xs,xo,**kw):
    bs,Ls=bands(xs); bo,Lo=bands(xo)
    F=lambda L:np.maximum(0,np.diff(L[:,::2],axis=1,prepend=L[:,:1:1]))
    Fs=F(Ls); Fo=F(Lo)
    c,off,S,l=viterbi_offset(Fs,Fo,**kw)
    return (lambda t:t+np.interp(t,c,off)),bs,bo,S
def full(xs,xo,T,G,**kw):
    mp,bs,bo,S=global_v(xs,xo,**kw); dur=len(xs)/SR
    mp2=refine(mp,bs,bo,dur)
    res,rel,base=note_pipeline(mp2,bs,bo,T,G)
    return mp,mp2,res,rel,base
