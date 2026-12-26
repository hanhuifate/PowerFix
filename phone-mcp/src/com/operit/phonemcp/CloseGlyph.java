package com.operit.phonemcp;

/** Local contrast template. Both diagonals and empty axial gaps are required.
 * Return no point for competing icons, even when one scores slightly higher. */
final class CloseGlyph {
    static int[] find(byte[] gray,int w,int h) {
        if (w<180 || h<w || (long)w*h!=gray.length) return null;
        int[] found=null;
        int step=Math.max(1,w/480);
        for(int zone=0;zone<2;zone++) {
            int left=zone==0?w*67/100:w*39/100, right=zone==0?w*96/100:w*61/100;
            int top=zone==0?h/9:h*58/100, bottom=zone==0?h/2:h*93/100;
            for(int r=Math.max(5,w/110);r<=w/30;r+=step)
                for(int y=top;y<bottom;y+=step) for(int x=left;x<right && x+r+r/2<w;x+=step) {
                    int c=y*w+x,mid=gray[c]&255;
                    int ref=gray[c+r]&255;
                    if(Math.abs(mid-ref)<95) continue;
                    if(!matches(gray,c,w,r,mid,ref)) continue;
                    if(found!=null && (Math.abs(found[0]-x)>r || Math.abs(found[1]-y)>r)) return null;
                    found=new int[]{x,y,r};
                }
        }
        return found;
    }
    private static boolean matches(byte[] g,int c,int w,int r,int ink,int bg) {
        for(int v:new int[]{1,-1,w,-w}) {
            if(Math.abs((g[c+v*r]&255)-bg)>46 || Math.abs((g[c+v*(r*2/3)]&255)-bg)>46) return false;
        }
        for(int v:new int[]{w+1,w-1,-w+1,-w-1}) {
            for(int d=1;d<=r;d++) if(Math.abs((g[c+v*d]&255)-ink)>55) return false;
            if(Math.abs((g[c+v*(r+r/2)]&255)-bg)>55) return false;
        }
        return true;
    }
}
