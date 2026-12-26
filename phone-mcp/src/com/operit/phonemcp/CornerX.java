package com.operit.phonemcp;



/** Match four contrasting diagonal arms, rejecting plus signs, edges and filled discs. */
final class CornerX {
    static int[] find(int[] pixels,int w,int h,int min,int max){
        int best=0,bx=0,by=0,br=0;
        for(int r=min;r<=max;r+=Math.max(1,r/6)){
            int stride=Math.max(1,r/6);
            for(int y=r+1;y<h-r-1;y+=stride)for(int x=r+1;x<w-r-1;x+=stride){
                int c=y*w+x, score=0, sign=0;
                int center=pixels[c];
                for(int i=0;i<4;i++){
                    int d=(i+2)*r/5;
                    int bg=(pixels[c-d]+pixels[c+d]+pixels[c-d*w]+pixels[c+d*w])/4;
                    int delta=center-bg;
                    if(Math.abs(delta)<55 || delta*sign<0)break;
                    sign=delta>0?1:-1;
                    int worst=255;
                    for(int dx=-1;dx<=1;dx+=2)for(int dy=-1;dy<=1;dy+=2){
                        int k=c+dx*d+dy*d*w;
                        int ink=Math.max(sign*(pixels[k]-bg),Math.max(sign*(pixels[k+1]-bg),sign*(pixels[k-1]-bg)));
                        worst=Math.min(worst,ink);
                    }
                    if(worst<48)break;
                    score+=worst;
                    if(i==3 && score>best){best=score;bx=x;by=y;br=r;}
                }
            }
        }
        return best>=300?new int[]{bx,by,br,best}:null;
    }
}
