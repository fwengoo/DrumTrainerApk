exec(open('lab.py').read())
RES=[]
RES.append(metric(lambda t:t,'v0 raw (no alignment)'))
P=np.load('path.npy'); us=np.unique(P[:,0]); uo=savgol_filter(np.array([P[P[:,0]==s,1].mean() for s in us]),41,2)
RES.append(metric(lambda t:np.interp(t,us,uo),'v1 coarse chroma DTW'))
F=np.load('fine.npy'); fo=savgol_filter(F[:,1],9,1)
RES.append(metric(lambda t:np.interp(t,F[:,0],fo),'v2 + band DTW (flux)'))
