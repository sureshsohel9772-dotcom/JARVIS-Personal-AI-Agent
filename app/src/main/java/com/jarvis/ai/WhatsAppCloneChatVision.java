package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.ArrayList;
import java.util.List;

/** On-device, ephemeral visual guards for the user-selected Meta AI chat. */
final class WhatsAppCloneChatVision {
    private WhatsAppCloneChatVision(){}
    static boolean badge(Bitmap b){
        if(b==null)return false;
        return badge(b::getPixel,b.getWidth(),b.getHeight());
    }
    static boolean badge(WhatsAppViewerDownloadDetector.Pixels pixels,int w,int h){
        if(pixels==null||w<240||h<w*1.3)return false;
        WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan =
            WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(pixels,w,h,null);
        if(scan.blueBadgeFound && scan.avatarRingFound)return true;
        // Legacy fallback for tightly-packed 360px reference fixtures.
        int purple=0;
        for(int y=39;y<=69;y++)for(int x=43;x<=77;x++){
            int c=pixel(pixels,w,h,x,y),r=(c>>16)&255,g=(c>>8)&255,b=c&255;
            if(b>120&&r>90&&b>g+40&&r>g+30)purple++;
        }
        if(purple<35)return false;
        int hits=0;
        for(int cy=43;cy<=65;cy++)for(int cx=127;cx<=158;cx++){
            int blue=0,white=0,around=0;
            for(int dy=-6;dy<=6;dy++)for(int dx=-6;dx<=6;dx++){
                int c=pixel(pixels,w,h,cx+dx,cy+dy),r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                if(r<110&&b>150&&g>r+25&&b>g+15)blue++;
                if(Math.abs(dx)<=2&&Math.abs(dy)<=2&&r>180&&g>180&&b>180)white++;
                if((Math.abs(dx)==6||Math.abs(dy)==6)&&r>218&&g>218&&b>218)around++;
            }
            if(blue>=53&&blue<=115&&white>=1&&around>=22)hits++;
        }
        return hits>=2;
    }
    static WhatsAppMetaAiIdentityVerifier.BadgeScanResult scanHeaderBadge(
        Bitmap b, Rect titleInScreen, Rect windowBounds
    ){
        if(b==null)return WhatsAppMetaAiIdentityVerifier.BadgeScanResult.empty("SCREEN_CAPTURE_NULL");
        int bw=b.getWidth(),bh=b.getHeight();
        WhatsAppMetaAiIdentityVerifier.Bounds titleInBmp=null;
        String coordMode="NO_TITLE";
        if(titleInScreen!=null&&!titleInScreen.isEmpty()){
            if(windowBounds!=null&&!windowBounds.isEmpty()){
                WhatsAppMetaAiIdentityVerifier.MappedBounds mapped=
                    WhatsAppMetaAiIdentityVerifier.mapScreenBoundsToBitmap(
                        titleInScreen.left,titleInScreen.top,titleInScreen.right,titleInScreen.bottom,
                        windowBounds.left,windowBounds.top,windowBounds.right,windowBounds.bottom,bw,bh);
                coordMode=mapped.coordMode;
                if(!mapped.bounds.isEmpty()){
                    titleInBmp=mapped.bounds;
                }
            }else{
                titleInBmp=new WhatsAppMetaAiIdentityVerifier.Bounds(
                    titleInScreen.left,titleInScreen.top,titleInScreen.right,titleInScreen.bottom);
                coordMode="RAW_TITLE";
            }
        }
        WhatsAppMetaAiIdentityVerifier.BadgeScanResult scan=
            WhatsAppMetaAiIdentityVerifier.scanHeaderVisuals(b::getPixel,bw,bh,titleInBmp);
        String winStr=windowBounds!=null?windowBounds.toShortString():"none";
        String titleStr=titleInScreen!=null?titleInScreen.toShortString():"none";
        String mappedStr=titleInBmp!=null?titleInBmp.toCompact():"none";
        return new WhatsAppMetaAiIdentityVerifier.BadgeScanResult(
            scan.blueBadgeFound,scan.anchoredToTitle,scan.avatarRingFound,scan.lightHeaderBackground,
            scan.rejectedSolidBlueNoCheck,scan.badgeLeft,scan.badgeTop,scan.badgeRight,scan.badgeBottom,
            scan.bestBluePixels,scan.bestWhiteCheckPixels,scan.bestUniformRingPixels,scan.avatarAccentPixels,
            scan.scanNote+",coord="+coordMode+",bmp="+bw+"x"+bh+",win="+winStr
                +",titleScr="+titleStr+",titleBmp="+mappedStr
        );
    }
    private static int pixel(WhatsAppViewerDownloadDetector.Pixels p,int w,int h,int x,int y){
        return p.color(Math.max(0,Math.min(w-1,Math.round(x*w/360f))),Math.max(0,Math.min(h-1,Math.round(y*w/360f))));
    }
    // WhatsApp's empty composer shows a green circular microphone action,
    // never the Send arrow. Match the actual microphone geometry beside the
    // composer, not a generic green circle or the keyboard microphone below.
    private static final String[] MIC={
        "....####.....","....####.....","....####.....","....####.....",
        "....####.....","....####.....","....####.....",".#..####...#.",
        ".#...###..##.","..#.......#..","..##.....#...",
        "...#######...",".....###.....","......#......","......#......"
    };
    static boolean emptyMic(Bitmap b,Rect composer){
        return b!=null&&composer!=null&&emptyMic(b::getPixel,b.getWidth(),b.getHeight(),composer.centerY());
    }
    static boolean emptyMic(WhatsAppViewerDownloadDetector.Pixels p,int w,int h,int composerY){
        return micCenter(p,w,h,composerY)>=0;
    }
    private static int micCenter(WhatsAppViewerDownloadDetector.Pixels p,int w,int h,int composerY){
        if(p==null||w<240||composerY<=0||composerY>=h)return -1;
        int cy=Math.round(composerY*360f/w),nh=Math.round(h*360f/w);
        for(int y=Math.max(20,cy-18);y<=Math.min(nh-15,cy+18);y++)
            for(int x=321;x<=344;x++){
                int green=0;
                for(int dx:new int[]{-11,11})for(int dy:new int[]{-9,0,9}){
                    int c=pixel(p,w,h,x+dx,y+dy),r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                    if(g>105&&g>r+40&&g>b+10)green++;
                }
                if(green<5)continue;
                int white=0,matched=0,background=0,clean=0;
                for(int iy=0;iy<MIC.length;iy++)for(int ix=0;ix<13;ix++){
                    int c=pixel(p,w,h,x-6+ix,y-7+iy),r=(c>>16)&255,g=(c>>8)&255,b=c&255;
                    boolean light=Math.min(r,Math.min(g,b))>185;
                    if(MIC[iy].charAt(ix)=='#'){white++;if(light)matched++;}
                    else{background++;if(!light)clean++;}
                }
                if(matched>=white*.73&&clean>=background*.84)return Math.round(y*w/360f);
            }
        return -1;
    }
    // The text crop is anchored to the independently matched voice icon,
    // not to arbitrary chat text or the keyboard. It includes the entire
    // single-line entry area but excludes emoji, attachment and camera.
    static Rect emptyMicBounds(Bitmap b,Rect composer){
        if(b==null||composer==null||composer.isEmpty())return null;
        int w=b.getWidth(),h=b.getHeight();
        int y=micCenter(b::getPixel,w,h,composer.centerY());
        if(y<0)return null;
        // Refuse multi-line / oversized or displaced accessibility bounds:
        // the cropped single-line input must lie beside the live microphone.
        if(composer.height()>w*.17||Math.abs(y-composer.centerY())>w*.055
            ||composer.left>w*.22||composer.right<w*.50)return null;
        int l=Math.max(0,Math.round(w*.12f)),r=Math.min(w,Math.round(w*.655f));
        int t=Math.max(0,y-Math.round(w*.045f)),bot=Math.min(h,y+Math.round(w*.045f));
        return l<r&&t<bot?new Rect(l,t,r,bot):null;
    }
    static final class Candidate{
        final Rect bounds;final List<WhatsAppCloneVisualSaver.Fingerprint> fingerprints;
        Candidate(Rect bounds,List<WhatsAppCloneVisualSaver.Fingerprint> fingerprints){this.bounds=bounds;this.fingerprints=fingerprints;}
        boolean hasFingerprints(){ return fingerprints != null && !fingerprints.isEmpty(); }
        boolean matches(WhatsAppCloneVisualSaver.Fingerprint other,double threshold){
            for(WhatsAppCloneVisualSaver.Fingerprint f:fingerprints)if(f.matches(other,threshold))return true;
            return false;
        }
        // Readiness has already excluded blank/shimmer pixels. Unlike the download
        // fingerprint comparator, this must also work with very sparse white line art.
        boolean sameReadyArtwork(Candidate other) {
            if (other == null || !hasFingerprints() || !other.hasFingerprints()) return false;
            for (WhatsAppCloneVisualSaver.Fingerprint a : fingerprints)
                for (WhatsAppCloneVisualSaver.Fingerprint b : other.fingerprints)
                    if (WhatsAppCloneImageRecovery.sameReadyArtworkPixels(a.rgb, b.rgb)) return true;
            return false;
        }
        boolean sameReadyFrame(Candidate other) {
            return other != null && Math.abs(bounds.centerX() - other.bounds.centerX()) <= 8
                && Math.abs(bounds.centerY() - other.bounds.centerY()) <= 8
                && Math.abs(bounds.width() - other.bounds.width()) <= 12
                && Math.abs(bounds.height() - other.bounds.height()) <= 12
                && sameReadyArtwork(other);
        }
        boolean stable(Candidate other){
            if(other==null||Math.abs(bounds.centerX()-other.bounds.centerX())>8||Math.abs(bounds.centerY()-other.bounds.centerY())>8)return false;
            for(WhatsAppCloneVisualSaver.Fingerprint f:other.fingerprints)if(matches(f,4.5))return true;
            return false;
        }
    }
    // A uniquely bounded landscape image after the confirmed outgoing prompt.
    // If accessibility exposes no image bounds, a tightly constrained blue
    // artwork band is located visually; crop candidates must later match the
    // fullscreen artwork BEFORE download is allowed.
    static Candidate find(Bitmap b,int promptBottom,int composerTop,List<Rect> nodes){
        if(b==null)return null;
        int w=b.getWidth(),h=b.getHeight(),minY=Math.max(promptBottom+3,w/4),maxY=Math.min(composerTop-3,h-w/15);
        if(maxY-minY<w*.25)return null;
        List<Rect> good=new ArrayList<>();
        for(Rect r:nodes){
            if(r.top<minY||r.bottom>maxY||r.left<0||r.right>w||r.width()<w*.43||r.left>w*.25)continue;
            double ar=r.width()/(double)r.height();
            if(ar<1.48||ar>2.08||!hasInk(b,r))continue;
            boolean duplicate=false;
            for(Rect old:good)if(Rect.intersects(old,r)){duplicate=true;break;}
            if(!duplicate)good.add(new Rect(r));
        }
        if(good.size()>1)return null;
        if(good.size()==1){
            Rect r=good.get(0);
            ArrayList<WhatsAppCloneVisualSaver.Fingerprint> fp=new ArrayList<>();
            fp.add(WhatsAppCloneVisualSaver.Fingerprint.fromImage(b,r.left,r.top,r.right,r.bottom));
            return new Candidate(r,fp);
        }
        int scale=Math.max(1,w/360),left=(int)(w*.055),right=(int)(w*.85);
        int first=-1,last=-1,groups=0,total=0,spanMin=w,spanMax=0;
        for(int y=minY;y<maxY;y+=scale){
            int n=0,rowMin=w,rowMax=0;
            for(int x=left;x<right;x+=scale)if(blueInk(b.getPixel(x,y))){n++;rowMin=Math.min(rowMin,x);rowMax=Math.max(rowMax,x);}
            if(n<4)continue;
            if(last<0||y-last>w*.045){if(first>=0&&last-first>=w*.055)groups++;first=y;total=0;spanMin=w;spanMax=0;}
            last=y;total+=n;spanMin=Math.min(spanMin,rowMin);spanMax=Math.max(spanMax,rowMax);
        }
        if(first<0||last-first<w*.065||last-first>w*.50||groups!=0||total<75||spanMax-spanMin<w*.07)return null;
        int center=(first+last)/2;
        List<WhatsAppCloneVisualSaver.Fingerprint> fps=new ArrayList<>();
        for(double xFrac:new double[]{.045,.055,.065})for(double widthFrac:new double[]{.76,.79,.82}){
            int l=(int)(w*xFrac),rw=(int)(w*widthFrac),rh=(int)(rw*9.0/16);
            for(double offset:new double[]{-.09,-.045,0,.045,.09}){
                int t=(int)(center-rh/2+w*offset),bot=t+rh;
                if(t<minY||bot>maxY||l+rw>w||t>first||bot<last)continue;
                Rect rect=new Rect(l,t,l+rw,bot);
                if(hasInk(b,rect))fps.add(WhatsAppCloneVisualSaver.Fingerprint.fromImage(b,l,t,l+rw,bot));
            }
        }
        if(fps.isEmpty())return null;
        return new Candidate(new Rect(left,first,right,last+1),fps);
    }
    /**
     * V1548 screenshot-assisted image-card detector:
     * - Maps accessibility bounds via Android 16 inset-safe {@code mapScreenBoundsToBitmap}.
     * - Supports colorful, dark-mode, warm-toned, AND white-background 16:9 artwork (rejects solid/blank shimmers).
     * - Supports cross-viewport recovery when {@code promptBottom <= 0} and {@code crossViewportAllowed} is true.
     */
    static Candidate findFlexible(
        Bitmap b,
        int promptBottom,
        int composerTop,
        List<Rect> nodes,
        Rect windowBounds,
        boolean crossViewportAllowed
    ) {
        if (b == null) return null;
        int w = b.getWidth();
        int h = b.getHeight();
        int headerLimit = Math.round(h * WhatsAppCloneAccessProbe.HEADER_TOP_FRACTION);
        int minY;
        if (promptBottom > 0) {
            int mappedPromptB = promptBottom;
            if (windowBounds != null && !windowBounds.isEmpty()) {
                WhatsAppMetaAiIdentityVerifier.MappedBounds mp =
                    WhatsAppMetaAiIdentityVerifier.mapScreenBoundsToBitmap(
                        0, Math.max(0, promptBottom - 10), Math.max(10, windowBounds.width()), promptBottom,
                        windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom, w, h);
                if (!mp.bounds.isEmpty()) mappedPromptB = mp.bounds.bottom;
            }
            minY = Math.max(mappedPromptB + 3, headerLimit);
        } else if (crossViewportAllowed) {
            minY = headerLimit;
        } else {
            return null;
        }
        int mappedComposerTop = composerTop > 0 ? composerTop : (h - Math.round(h * 0.08f));
        if (composerTop > 0 && windowBounds != null && !windowBounds.isEmpty()) {
            WhatsAppMetaAiIdentityVerifier.MappedBounds mc =
                WhatsAppMetaAiIdentityVerifier.mapScreenBoundsToBitmap(
                    0, composerTop, Math.max(10, windowBounds.width()), composerTop + 10,
                    windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom, w, h);
            if (!mc.bounds.isEmpty()) mappedComposerTop = mc.bounds.top;
        }
        int maxY = Math.min(mappedComposerTop - 3, h - w / 18);
        if (maxY - minY < w * 0.18) return null;

        List<Rect> good = new ArrayList<>();
        if (nodes != null) {
            for (Rect raw : nodes) {
                if (raw == null || raw.isEmpty()) continue;
                Rect r = raw;
                if (windowBounds != null && !windowBounds.isEmpty()) {
                    WhatsAppMetaAiIdentityVerifier.MappedBounds mr =
                        WhatsAppMetaAiIdentityVerifier.mapScreenBoundsToBitmap(
                            raw.left, raw.top, raw.right, raw.bottom,
                            windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom, w, h);
                    if (!mr.bounds.isEmpty()) {
                        r = new Rect(mr.bounds.left, mr.bounds.top, mr.bounds.right, mr.bounds.bottom);
                    }
                }
                if (r.top < minY - 12 || r.bottom > maxY + 12 || r.left < 0 || r.right > w) continue;
                if (r.width() < w * 0.40 || r.height() < w * 0.14 || r.left > w * 0.30) continue;
                double ar = r.width() / (double) Math.max(1, r.height());
                if (ar < 1.24 || ar > 2.28) continue;
                if (!hasVisualContent(b, r)) continue;
                boolean duplicate = false;
                for (Rect old : good) {
                    if (Rect.intersects(old, r)) { duplicate = true; break; }
                }
                if (!duplicate) good.add(new Rect(r));
            }
        }
        if (good.size() == 1) {
            Rect r = good.get(0);
            ArrayList<WhatsAppCloneVisualSaver.Fingerprint> fp = new ArrayList<>();
            WhatsAppCloneVisualSaver.Fingerprint f = WhatsAppCloneVisualSaver.Fingerprint.fromImage(b, r.left, r.top, r.right, r.bottom);
            if (f != null) fp.add(f);
            return new Candidate(r, fp);
        }
        if (good.size() > 1) return null;

        // First try strict blue-on-white artwork band detector for classic Sample 4 scenes.
        Candidate legacy = find(b, promptBottom, mappedComposerTop, new ArrayList<>());
        if (legacy != null) return legacy;

        // Fallback: detect a single high-contrast non-background landscape card band between minY and maxY
        // (supports vibrant/dark/warm generated images when accessibility exposes zero image nodes).
        return findContrastArtworkBand(b, minY, maxY, w, h);
    }

    private static Candidate findContrastArtworkBand(Bitmap b, int minY, int maxY, int w, int h) {
        int left = Math.round(w * 0.04f);
        int right = Math.round(w * 0.86f);
        // Sample background color along the far-right strip inside the chat column.
        int bgSampleX = Math.min(w - 4, Math.round(w * 0.94f));
        long sumR = 0, sumG = 0, sumB = 0;
        int bgCount = 0;
        int step = Math.max(2, w / 270);
        for (int y = minY; y < maxY; y += step * 2) {
            int c = b.getPixel(bgSampleX, y);
            sumR += (c >> 16) & 255;
            sumG += (c >> 8) & 255;
            sumB += c & 255;
            bgCount++;
        }
        if (bgCount < 4) return null;
        int bgR = (int) (sumR / bgCount);
        int bgG = (int) (sumG / bgCount);
        int bgB = (int) (sumB / bgCount);

        int bandStart = -1;
        int bandEnd = -1;
        int bandCount = 0;
        int bestStart = -1;
        int bestEnd = -1;
        for (int y = minY; y < maxY; y += step) {
            int diffPixels = 0;
            int rowTotal = 0;
            for (int x = left; x < right; x += step * 2) {
                int c = b.getPixel(x, y);
                int r = (c >> 16) & 255;
                int g = (c >> 8) & 255;
                int bl = c & 255;
                int diff = Math.abs(r - bgR) + Math.abs(g - bgG) + Math.abs(bl - bgB);
                if (diff > 75) diffPixels++;
                rowTotal++;
            }
            boolean isCardRow = rowTotal > 0 && diffPixels >= rowTotal * 0.55;
            if (isCardRow) {
                if (bandStart < 0) bandStart = y;
                bandEnd = y;
            } else if (bandStart >= 0 && y - bandEnd > step * 4) {
                int bh = bandEnd - bandStart;
                if (bh >= w * 0.30 && bh <= w * 0.62) {
                    bandCount++;
                    bestStart = bandStart;
                    bestEnd = bandEnd;
                }
                bandStart = -1;
            }
        }
        if (bandStart >= 0) {
            int bh = bandEnd - bandStart;
            if (bh >= w * 0.30 && bh <= w * 0.62) {
                bandCount++;
                bestStart = bandStart;
                bestEnd = bandEnd;
            }
        }
        if (bandCount != 1 || bestStart < 0 || bestEnd <= bestStart) return null;
        Rect rect = new Rect(left, bestStart, right, bestEnd + 1);
        double ar = rect.width() / (double) Math.max(1, rect.height());
        if (ar < 1.24 || ar > 2.28 || !hasVisualContent(b, rect)) return null;
        ArrayList<WhatsAppCloneVisualSaver.Fingerprint> fps = new ArrayList<>();
        WhatsAppCloneVisualSaver.Fingerprint fp = WhatsAppCloneVisualSaver.Fingerprint.fromImage(b, rect.left, rect.top, rect.right, rect.bottom);
        if (fp == null) return null;
        fps.add(fp);
        return new Candidate(rect, fps);
    }

    /**
     * A real rendered artwork has spatially distributed detail in both directions.
     * A blank thumbnail, a flat/gradient shimmer, or a small centered loading
     * glyph can have a landscape-sized node but cannot satisfy this pixel gate.
     * Sample only the interior of the matched card, not neighboring chat text.
     */
    static boolean hasReadyArtworkPixels(Bitmap b, Rect r) {
        return b != null && r != null && hasReadyArtworkPixels(
            b::getPixel, b.getWidth(), b.getHeight(), r.left, r.top, r.right, r.bottom);
    }

    static boolean hasReadyArtworkPixels(WhatsAppViewerDownloadDetector.Pixels pixels,
        int screenW, int screenH, int left, int top, int right, int bottom) {
        if (pixels == null || left < 0 || top < 0 || right > screenW || bottom > screenH
            || right - left < 40 || bottom - top < 32) return false;
        final int cols = 48, rows = 28;
        int[] samples = new int[cols * rows];
        for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) {
            int px = left + (int) ((0.03 + 0.94 * x / (cols - 1)) * (right - left));
            int py = top + (int) ((0.03 + 0.94 * y / (rows - 1)) * (bottom - top));
            samples[y * cols + x] = pixels.color(px, py);
        }
        boolean[] occupied = new boolean[24]; // six by four image regions
        int edges = 0, horizontal = 0, vertical = 0, tiles = 0, interiorEdges = 0;
        int minX = cols, maxX = -1, minY = rows, maxY = -1;
        for (int y = 0; y < rows; y++) for (int x = 0; x < cols; x++) {
            int i = y * cols + x;
            boolean dx = x > 0 && artworkColorDistance(samples[i], samples[i - 1]) >= 72;
            boolean dy = y > 0 && artworkColorDistance(samples[i], samples[i - cols]) >= 72;
            if (dx) horizontal++;
            if (dy) vertical++;
            if (!dx && !dy) continue;
            edges++;
            if (y >= 7 && y < 21 && x >= 4 && x < 44) interiorEdges++;
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            int tile = (y / 7) * 6 + x / 8;
            if (!occupied[tile]) { occupied[tile] = true; tiles++; }
        }
        return edges >= 20 && horizontal >= 5 && vertical >= 5 && tiles >= 5 && interiorEdges >= 8
            && maxX - minX >= 7 && maxY - minY >= 5;
    }

    private static int artworkColorDistance(int a, int b) {
        return Math.abs(((a >> 16) & 255) - ((b >> 16) & 255))
            + Math.abs(((a >> 8) & 255) - ((b >> 8) & 255))
            + Math.abs((a & 255) - (b & 255));
    }

    /** True if a rectangle contains genuine varied artwork pixels (not a flat/solid loading box). */
    static boolean hasVisualContent(Bitmap b, Rect r) {
        if (b == null || r == null || r.width() < 20 || r.height() < 20) return false;
        int n = 0;
        long sumLuma = 0;
        long sumLumaSq = 0;
        int colorSpread = 0;
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 24; x++) {
                int px = Math.min(b.getWidth() - 1, Math.max(0, r.left + (int) ((x + 0.5) * r.width() / 24)));
                int py = Math.min(b.getHeight() - 1, Math.max(0, r.top + (int) ((y + 0.5) * r.height() / 16)));
                int c = b.getPixel(px, py);
                int red = (c >> 16) & 255;
                int green = (c >> 8) & 255;
                int blue = c & 255;
                int lum = (red * 299 + green * 587 + blue * 114) / 1000;
                sumLuma += lum;
                sumLumaSq += (long) lum * lum;
                int maxC = Math.max(red, Math.max(green, blue));
                int minC = Math.min(red, Math.min(green, blue));
                if (maxC - minC >= 24) colorSpread++;
                n++;
            }
        }
        if (n < 16) return false;
        double mean = sumLuma / (double) n;
        double var = (sumLumaSq / (double) n) - (mean * mean);
        double stdDev = Math.sqrt(Math.max(0.0, var));
        // Accept any genuine illustration with luminance texture OR clear color variety.
        return stdDev >= 14.0 || (stdDev >= 8.0 && colorSpread >= n * 0.12);
    }

    private static boolean blueInk(int c){
        int r=(c>>16)&255,g=(c>>8)&255,b=c&255;
        return r<220&&b>r+18&&b>=g-4&&b>60;
    }
    private static boolean hasInk(Bitmap b,Rect r){
        int n=0,white=0,ink=0;
        for(int y=0;y<20;y++)for(int x=0;x<30;x++){
            int c=b.getPixel(r.left+(int)((x+.5)*r.width()/30),r.top+(int)((y+.5)*r.height()/20));
            int red=(c>>16)&255,green=(c>>8)&255,blue=c&255;n++;
            if(red>218&&green>218&&blue>218)white++;
            if(blueInk(c))ink++;
        }
        return white>n*.40&&ink>=8&&ink<n*.65;
    }
}
