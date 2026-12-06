package com.rr.vnc;

final class NativeViewport {
    static int[] resolve(int physicalWidth,int physicalHeight,boolean landscape) {
        if(physicalWidth<320||physicalHeight<320){physicalWidth=1080;physicalHeight=1920;}
        int shortSide=Math.min(physicalWidth,physicalHeight),longSide=Math.max(physicalWidth,physicalHeight);
        double scale=Math.min(1.0,Math.min(8192.0/longSide,Math.sqrt(16777216.0/((double)shortSide*longSide))));
        shortSide=(int)Math.round(shortSide*scale);longSide=(int)Math.round(longSide*scale);
        return landscape?new int[]{longSide,shortSide}:new int[]{shortSide,longSide};
    }
}
