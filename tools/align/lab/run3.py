exec(open('run2.py').read().split("for kw,name in")[0])
import itertools
for kw,name in [(dict(win=1.5,smooth=0.75,hop=0.5),'v3e 1.5s win hop.5'),(dict(win=2.0,smooth=1.0,hop=0.5),'v3f 2s hop.5'),(dict(win=2.0,smooth=1.0,hop=0.5,iters=2),'v3g 2s hop.5 x2'),(dict(win=2.0,smooth=0.7,hop=0.5,iters=2,maxlag=0.08),'v3h smooth.7 lag80 x2'),(dict(win=2.0,smooth=1.0,hop=0.5,bandsel=('low','snr')),'v3i bands low+snr'),(dict(win=2.0,smooth=1.0,hop=0.5,bandsel=('low','mid','snr','hi')),'v3j all bands')]:
    mp=refine(base,**kw); RES.append(metric(mp,name))
