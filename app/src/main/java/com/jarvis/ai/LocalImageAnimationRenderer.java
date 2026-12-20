package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.opengl.EGL14;
import android.opengl.EGLExt;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.view.Surface;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Offline H.264 encoder: only texture, masks and translation. No text synthesis or AI redraw. */
final class LocalImageAnimationRenderer {
    static final int WIDTH=1280, HEIGHT=720, FPS=30;
    private static final int EGL_RECORDABLE_ANDROID=0x3142;
    private LocalImageAnimationRenderer() {}
    static final class RenderInfo {
        final int layers,scriptMatches,ocrLines,textLayers,iconLayers;
        RenderInfo(int layers,int matches,int lines){this(layers,matches,lines,0,0);}
        RenderInfo(int layers,int matches,int lines,int texts,int icons){this.layers=layers;scriptMatches=matches;ocrLines=lines;textLayers=texts;iconLayers=icons;}
    }

    static RenderInfo render(File source, File dest, int seconds, String script) throws IOException, InterruptedException {
        if (seconds!=4 && seconds!=6 && seconds!=8) throw new IOException("Invalid animation duration");
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(source.getAbsolutePath(),bounds);
        if(bounds.outWidth<=0 || bounds.outHeight<=0) throw new IOException("Source image unreadable");
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inSampleSize=1;
        while(Math.max(bounds.outWidth,bounds.outHeight)/opts.inSampleSize>4096) opts.inSampleSize*=2;
        opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
        Bitmap image=BitmapFactory.decodeFile(source.getAbsolutePath(),opts);
        if(image==null) throw new IOException("Source image decode failed");
        MediaCodec codec=null;
        Surface surface=null;
        MediaMuxer muxer=null;
        GlScene gl=null;
        boolean started=false, success=false;
        Drain drain=null;
        try {
            final int sampleW=320, sampleH=180;
            Bitmap sample=Bitmap.createScaledBitmap(image,sampleW,sampleH,true);
            int[] pixels=new int[sampleW*sampleH];
            sample.getPixels(pixels,0,sampleW,0,0,sampleW,sampleH);
            if(sample!=image) sample.recycle();
            java.util.List<InfographicLayerPlan.Label> labels=InfographicOcr.read(image,sampleW,sampleH);
            checkInterrupted();
            ArtworkRevealPlan plan=ArtworkRevealPlan.analyze(pixels,sampleW,sampleH,script,labels);
            int color=sampleBackdrop(pixels,sampleW,sampleH);
            MediaFormat format=MediaFormat.createVideoFormat("video/avc",WIDTH,HEIGHT);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE,7_000_000);
            format.setInteger(MediaFormat.KEY_FRAME_RATE,FPS);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
            codec=MediaCodec.createEncoderByType("video/avc");
            codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface=codec.createInputSurface();
            codec.start(); started=true;
            muxer=new MediaMuxer(dest.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            drain=new Drain(codec,muxer);
            Bitmap backdrop=makeBackdrop(image,plan,color);
            Bitmap mask=null;
            try {mask=makeMask(plan);gl=new GlScene(surface,image,backdrop,mask,color,plan);} finally {backdrop.recycle();if(mask!=null)mask.recycle();}
            long deadline=android.os.SystemClock.elapsedRealtime()+90_000L;
            int frames=seconds*FPS;
            for(int f=0;f<frames;f++) {
                checkInterrupted();
                if(android.os.SystemClock.elapsedRealtime()>deadline) throw new IOException("Local encoder timed out");
                drain.run(false);
                gl.draw(InfographicLayerPlan.progress(f,frames),
                    (long)f*1_000_000_000L/FPS);
            }
            codec.signalEndOfInputStream();
            drain.run(true);
            if(!drain.started || drain.samples<=0) throw new IOException("Encoder produced no video samples");
            muxer.stop(); drain.started=false;
            success=true;
            return new RenderInfo(plan.layers.size(),plan.scriptMatchedLayers,labels.size(),plan.textLayers,plan.iconLayers);
        } catch (RuntimeException e) {
            throw new IOException("Android video encoder: "+e.getMessage(),e);
        } finally {
            if(gl!=null) gl.close();
            if(codec!=null) {
                if(started) try {codec.stop();} catch(RuntimeException ignored){}
                try {codec.release();} catch(RuntimeException ignored){}
            }
            if(surface!=null) surface.release();
            if(muxer!=null) {
                if(drain!=null && drain.started) try {muxer.stop();} catch(RuntimeException ignored){}
                try {muxer.release();} catch(RuntimeException ignored){}
            }
            image.recycle();
            if(!success) dest.delete();
        }
    }

    private static void checkInterrupted() throws InterruptedException {
        if(Thread.currentThread().isInterrupted()) throw new InterruptedException("Local animation interrupted");
    }

    private static int sampleBackdrop(int[] p,int w,int h) {
        // Median of a few corner samples avoids a single outline or dark corner.
        int[] rs=new int[16], gs=new int[16], bs=new int[16];
        int k=0;
        for(int y:new int[]{2,6,h-7,h-3}) for(int x:new int[]{2,6,w-7,w-3}) {
            int c=p[y*w+x]; rs[k]=(c>>16)&255; gs[k]=(c>>8)&255; bs[k++]=c&255;
        }
        java.util.Arrays.sort(rs); java.util.Arrays.sort(gs);java.util.Arrays.sort(bs);
        return 0xff000000|(rs[8]<<16)|(gs[8]<<8)|bs[8];
    }

    /** Retain the actual background outside artwork groups and cover groups with a clean source patch. */
    private static Bitmap makeBackdrop(Bitmap image,ArtworkRevealPlan plan,int color) {
        Bitmap out=image.copy(Bitmap.Config.ARGB_8888,true);
        if(out==null)throw new IllegalStateException("Backdrop allocation failed");
        Canvas canvas=new Canvas(out);Paint paint=new Paint();
        Bitmap tile=null;
        try {
            if(plan.blankPatch!=null){
                Rect rect=toPixels(plan.blankPatch,plan,image);
                tile=Bitmap.createBitmap(image,rect.left,rect.top,rect.width(),rect.height());
                paint.setShader(new BitmapShader(tile,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT));
            } else paint.setColor(color);
            // A clean source patch fills the backdrop at its original scale.
            // No faded silhouettes or panel outlines on the initially blank page.
            canvas.drawRect(0,0,out.getWidth(),out.getHeight(),paint);
            return out;
        } catch(RuntimeException e){out.recycle();throw e;}
        finally {if(tile!=null&&tile!=image)tile.recycle();}
    }

    private static Bitmap makeMask(ArtworkRevealPlan plan){
        int[] colors=new int[plan.owners.length];
        for(int i=0;i<colors.length;i++)colors[i]=0xff000000|(plan.owners[i]<<16);
        return Bitmap.createBitmap(colors,plan.width,plan.height,Bitmap.Config.ARGB_8888);
    }

    private static Rect toPixels(InfographicLayerPlan.Box b,ArtworkRevealPlan p,Bitmap image){
        return new Rect((int)Math.round(image.getWidth()*b.left/(double)p.width),
            (int)Math.round(image.getHeight()*b.top/(double)p.height),
            (int)Math.round(image.getWidth()*b.right/(double)p.width),
            (int)Math.round(image.getHeight()*b.bottom/(double)p.height));
    }

    private static final class Drain {
        final MediaCodec codec;
        final MediaMuxer muxer;
        boolean started;
        int track=-1,samples=0;
        Drain(MediaCodec c,MediaMuxer m){codec=c;muxer=m;}
        void run(boolean eos) throws IOException,InterruptedException {
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            long deadline=android.os.SystemClock.elapsedRealtime()+15_000L;
            while(true) {
                checkInterrupted();
                int out=codec.dequeueOutputBuffer(info,eos?10_000:0);
                if(out==MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if(!eos) return;
                    if(android.os.SystemClock.elapsedRealtime()>deadline) throw new IOException("Encoder EOS timeout");
                    continue;
                }
                if(out==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if(started) throw new IOException("Unexpected encoder format change");
                    track=muxer.addTrack(codec.getOutputFormat()); muxer.start(); started=true;
                    continue;
                }
                if(out<0) continue;
                boolean end=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                try {
                    ByteBuffer bytes=codec.getOutputBuffer(out);
                    if(bytes!=null && info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                        if(!started) throw new IOException("Video format missing");
                        bytes.position(info.offset); bytes.limit(info.offset+info.size);
                        muxer.writeSampleData(track,bytes,info); samples++;
                    }
                } finally {codec.releaseOutputBuffer(out,false);}
                if(end) return;
            }
        }
    }

    private static final class GlScene {
        EGLDisplay display=EGL14.EGL_NO_DISPLAY;
        EGLContext context=EGL14.EGL_NO_CONTEXT;
        EGLSurface window=EGL14.EGL_NO_SURFACE;
        int program,texture,backdropTexture,maskTexture,pos,uv,sampler,alpha,maskSampler,layerUniform;
        final float r,g,b,sx,sy;
        final ArtworkRevealPlan plan;
        final FloatBuffer vertices;
        GlScene(Surface surface,Bitmap image,Bitmap backdrop,Bitmap mask,int bg,ArtworkRevealPlan plan) throws IOException {
            this.plan=plan;
            r=((bg>>16)&255)/255f;g=((bg>>8)&255)/255f;b=(bg&255)/255f;
            float imageRatio=image.getWidth()/(float)image.getHeight(), viewRatio=WIDTH/(float)HEIGHT;
            sx=Math.min(1f,imageRatio/viewRatio); sy=Math.min(1f,viewRatio/imageRatio);
            vertices=ByteBuffer.allocateDirect(16*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            try {
                display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
                int[] ver=new int[2];
                if(display==EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display,ver,0,ver,1)) throw new IOException("EGL initialize failed");
                int[] attrs={EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,
                    EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,EGL_RECORDABLE_ANDROID,1,EGL14.EGL_NONE};
                EGLConfig[] configs=new EGLConfig[1]; int[] n=new int[1];
                if(!EGL14.eglChooseConfig(display,attrs,0,configs,0,1,n,0)||n[0]<1) throw new IOException("Recordable EGL config missing");
                context=EGL14.eglCreateContext(display,configs[0],EGL14.EGL_NO_CONTEXT,new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE},0);
                window=EGL14.eglCreateWindowSurface(display,configs[0],surface,new int[]{EGL14.EGL_NONE},0);
                if(context==EGL14.EGL_NO_CONTEXT||window==EGL14.EGL_NO_SURFACE||!EGL14.eglMakeCurrent(display,window,window,context)) throw new IOException("Encoder surface binding failed");
                int vs=shader(GLES20.GL_VERTEX_SHADER,"attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv; void main(){gl_Position=vec4(aPos,0.0,1.0);vUv=aUv;}");
                int fs=shader(GLES20.GL_FRAGMENT_SHADER,"precision mediump float; varying vec2 vUv; uniform sampler2D uTex; uniform float uAlpha; uniform sampler2D uMask; uniform float uLayer; void main(){if(uLayer>0.5 && abs(texture2D(uMask,vUv).r*255.0-uLayer)>0.5)discard;vec4 c=texture2D(uTex,vUv);gl_FragColor=vec4(c.rgb,c.a*uAlpha);}");
                program=GLES20.glCreateProgram(); GLES20.glAttachShader(program,vs);GLES20.glAttachShader(program,fs);GLES20.glLinkProgram(program);
                int[] ok=new int[1]; GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0);
                GLES20.glDeleteShader(vs);GLES20.glDeleteShader(fs);
                if(ok[0]==0) throw new IOException("GL program link failed");
                pos=GLES20.glGetAttribLocation(program,"aPos");uv=GLES20.glGetAttribLocation(program,"aUv");
                alpha=GLES20.glGetUniformLocation(program,"uAlpha");sampler=GLES20.glGetUniformLocation(program,"uTex");
                texture=upload(image);
                backdropTexture=upload(backdrop);
                maskSampler=GLES20.glGetUniformLocation(program,"uMask");
                layerUniform=GLES20.glGetUniformLocation(program,"uLayer");
                maskTexture=upload(mask);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
            } catch(IOException|RuntimeException e){close();throw e;}
        }
        private int upload(Bitmap bitmap)throws IOException{
            int[] ts=new int[1];GLES20.glGenTextures(1,ts,0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,ts[0]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D,0,bitmap,0);
            if(GLES20.glGetError()!=GLES20.GL_NO_ERROR){
                GLES20.glDeleteTextures(1,ts,0);throw new IOException("Texture upload failed");
            }
            return ts[0];
        }
        void draw(float p,long pts) throws IOException {
            GLES20.glViewport(0,0,WIDTH,HEIGHT);
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glClearColor(r,g,b,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glUniform1i(sampler,0);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,maskTexture);
            GLES20.glUniform1i(maskSampler,1);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glUniform1f(layerUniform,0);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA,GLES20.GL_ONE_MINUS_SRC_ALPHA);
            quad(backdropTexture,0,0,1,1,1,0,0,1);
            if(p>=.84f){
                // Hold the complete original artwork, then move the entire page offscreen.
                float scroll=InfographicLayerPlan.ease((p-.88f)/.115f);
                if(scroll<1)quad(texture,0,0,1,1,1,-2*scroll,0,1);
            } else {
                for(int i=0;i<plan.layers.size();i++){
                    InfographicLayerPlan.Motion m=plan.motion(i,p);
                    if(m.alpha<=0)continue;
                    InfographicLayerPlan.Box b=plan.layers.get(i);
                    float l=b.left/(float)plan.width,t=b.top/(float)plan.height,
                        right=b.right/(float)plan.width,bottom=b.bottom/(float)plan.height;
                    GLES20.glUniform1f(layerUniform,i+1);
                    quad(texture,l,t,right,bottom,m.scale,m.dx*2,-m.dy*2,m.alpha);
                }
                if(p>=.78f){
                    GLES20.glUniform1f(layerUniform,0);
                    quad(texture,0,0,1,1,1,0,0,InfographicLayerPlan.ease((p-.78f)/.06f));
                }
            }
            GLES20.glDisableVertexAttribArray(pos);GLES20.glDisableVertexAttribArray(uv);
            GLES20.glDisable(GLES20.GL_BLEND);
            if(GLES20.glGetError()!=GLES20.GL_NO_ERROR || !EGLExt.eglPresentationTimeANDROID(display,window,pts) || !EGL14.eglSwapBuffers(display,window))
                throw new IOException("Encoder frame submission failed");
        }
        private void quad(int tex,float l,float t,float right,float bottom,float scale,float dx,float dy,float opacity){
            float x0=(2*l-1)*sx,x1=(2*right-1)*sx,y0=(1-2*t)*sy,y1=(1-2*bottom)*sy;
            float cx=(x0+x1)/2,cy=(y0+y1)/2;
            x0=cx+(x0-cx)*scale+dx;x1=cx+(x1-cx)*scale+dx;
            y0=cy+(y0-cy)*scale+dy;y1=cy+(y1-cy)*scale+dy;
            vertices.clear();
            vertices.put(x0).put(y1).put(l).put(bottom);
            vertices.put(x1).put(y1).put(right).put(bottom);
            vertices.put(x0).put(y0).put(l).put(t);
            vertices.put(x1).put(y0).put(right).put(t);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex);GLES20.glUniform1f(alpha,opacity);
            vertices.position(0);GLES20.glEnableVertexAttribArray(pos);GLES20.glVertexAttribPointer(pos,2,GLES20.GL_FLOAT,false,16,vertices);
            vertices.position(2);GLES20.glEnableVertexAttribArray(uv);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,vertices);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
        }
        void close(){
            if(display==EGL14.EGL_NO_DISPLAY)return;
            if(context!=EGL14.EGL_NO_CONTEXT && window!=EGL14.EGL_NO_SURFACE) {
                if(program!=0) GLES20.glDeleteProgram(program);
                if(texture!=0) GLES20.glDeleteTextures(1,new int[]{texture},0);
                if(backdropTexture!=0) GLES20.glDeleteTextures(1,new int[]{backdropTexture},0);
                if(maskTexture!=0) GLES20.glDeleteTextures(1,new int[]{maskTexture},0);
            }
            EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
            if(window!=EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display,window);
            if(context!=EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display,context);
            EGL14.eglReleaseThread();EGL14.eglTerminate(display);display=EGL14.EGL_NO_DISPLAY;
        }
        static int shader(int type,String source)throws IOException{
            int shader=GLES20.glCreateShader(type); GLES20.glShaderSource(shader,source);GLES20.glCompileShader(shader);
            int[] ok=new int[1]; GLES20.glGetShaderiv(shader,GLES20.GL_COMPILE_STATUS,ok,0);
            if(ok[0]==0){GLES20.glDeleteShader(shader);throw new IOException("GL shader compile failed");}
            return shader;
        }
    }
}

