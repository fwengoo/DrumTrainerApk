import sys; sys.path.insert(0,'.')
from gtj import *
syn=rawload('syn44.raw'); T=np.loadtxt('notes.csv',delimiter=',')[:,0]
seed=int(sys.argv[1]); org_n=len(np.fromfile('org44.raw',dtype='<i2'))//2
D2=make_D(org_n,seed+1)
Jy=np.loadtxt('out_realy.csv',delimiter=','); Jx=np.loadtxt('out_real.csv',delimiter=',')
rep('real mp3 vs warped copy',Jy[:,1]-truth(Jx[:,1],D2))
