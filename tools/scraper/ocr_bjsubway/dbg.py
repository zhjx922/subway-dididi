import sys;sys.path.insert(0,'.')
import bjocr
from PIL import Image
fn,fmt,ri,ti=sys.argv[1],sys.argv[2],int(sys.argv[3]),int(sys.argv[4])
a=bjocr.load(fn,fmt); m,rows=bjocr.glyph_rows(a,fmt,'A')
r=rows[ri]; print(len(rows)); print(r[1][ti-1:ti+3])
t=r[1][ti][0]; Image.fromarray((m[t[2]-8:t[3]+8,t[0]-60:t[0]+90]*255).astype('uint8')).resize((450,130)).save('/private/tmp/claude-501/s/801036396616/scratchpad/g.png')
