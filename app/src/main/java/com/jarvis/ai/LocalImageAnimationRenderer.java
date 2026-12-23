package com.jarvis.ai;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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

    static void render(File source, File dest, int seconds) throws IOException, InterruptedException {
        if (seconds!=4 && seconds!=6 && seconds!=8) throw new IOException("Invalid animation duration");
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(source.getAbsolutePath(),bounds);
        if(bounds.outWidth<=0 || bounds.outHeight<=0) throw new IOException("Source image unreadable");
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inSampleSize=1;
        // Keep peak RAM bounded on 133+ scene runs (~16MB max instead of ~64MB) while preserving full HD quality.
        while(Math.max(bounds.outWidth,bounds.outHeight)/opts.inSampleSize>2048) opts.inSampleSize*=2;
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
            try {
                sample.getPixels(pixels,0,sampleW,0,0,sampleW,sampleH);
            } finally {
                if(sample!=image) sample.recycle();
            }
            int[] cuts=LocalImageAnimationPlan.revealCuts(pixels,sampleW,sampleH);
            // A blank backdrop is sampled from the source corners. No artificial dot pattern.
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
            gl=new GlScene(surface,image,color);
            long deadline=android.os.SystemClock.elapsedRealtime()+90_000L;
            int frames=seconds*FPS;
            for(int f=0;f<frames;f++) {
                checkInterrupted();
                if(android.os.SystemClock.elapsedRealtime()>deadline) throw new IOException("Local encoder timed out");
                drain.run(false);
                gl.draw(LocalImageAnimationPlan.visibleWidth(cuts,sampleW,f,frames,WIDTH),
                    LocalImageAnimationPlan.scrollFraction(f,frames),
                    (long)f*1_000_000_000L/FPS);
            }
            codec.signalEndOfInputStream();
            drain.run(true);
            if(!drain.started || drain.samples<=0) throw new IOException("Encoder produced no video samples");
            muxer.stop(); drain.started=false;
            success=true;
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
        int program,texture,pos,uv,shift,sampler;
        final float r,g,b;
        final float imageWidthFraction;
        final FloatBuffer vertices;
        GlScene(Surface surface,Bitmap image,int bg) throws IOException {
            r=((bg>>16)&255)/255f;g=((bg>>8)&255)/255f;b=(bg&255)/255f;
            float imageRatio=image.getWidth()/(float)image.getHeight(), viewRatio=WIDTH/(float)HEIGHT;
            float sx=Math.min(1f,imageRatio/viewRatio), sy=Math.min(1f,viewRatio/imageRatio);
            imageWidthFraction=sx;
            // Bitmap row zero is the top; GL screen y increases from bottom.
            float[] v={-sx,-sy,0,1, sx,-sy,1,1, -sx,sy,0,0, sx,sy,1,0};
            vertices=ByteBuffer.allocateDirect(v.length*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            vertices.put(v).position(0);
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
                int vs=shader(GLES20.GL_VERTEX_SHADER,"attribute vec2 aPos; attribute vec2 aUv; uniform float uShift; varying vec2 vUv; void main(){gl_Position=vec4(aPos.x-uShift,aPos.y,0.0,1.0);vUv=aUv;}");
                int fs=shader(GLES20.GL_FRAGMENT_SHADER,"precision mediump float; varying vec2 vUv; uniform sampler2D uTex; void main(){gl_FragColor=texture2D(uTex,vUv);}");
                program=GLES20.glCreateProgram(); GLES20.glAttachShader(program,vs);GLES20.glAttachShader(program,fs);GLES20.glLinkProgram(program);
                int[] ok=new int[1]; GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0);
                GLES20.glDeleteShader(vs);GLES20.glDeleteShader(fs);
                if(ok[0]==0) throw new IOException("GL program link failed");
                pos=GLES20.glGetAttribLocation(program,"aPos");uv=GLES20.glGetAttribLocation(program,"aUv");
                shift=GLES20.glGetUniformLocation(program,"uShift");sampler=GLES20.glGetUniformLocation(program,"uTex");
                int[] ts=new int[1];GLES20.glGenTextures(1,ts,0);texture=ts[0];GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D,0,image,0);
                if(GLES20.glGetError()!=GLES20.GL_NO_ERROR) throw new IOException("Texture upload failed");
            } catch(IOException|RuntimeException e){close();throw e;}
        }
        void draw(int visible,float scroll,long pts) throws IOException {
            GLES20.glViewport(0,0,WIDTH,HEIGHT);
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glClearColor(r,g,b,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            if(visible>0 && scroll<1f) {
                GLES20.glEnable(GLES20.GL_SCISSOR_TEST);
                int revealRight = visible >= WIDTH ? WIDTH : Math.round(WIDTH * (1-imageWidthFraction)/2 + visible*imageWidthFraction);
                GLES20.glScissor(0,0,revealRight,HEIGHT);
                GLES20.glUseProgram(program);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);
                GLES20.glUniform1i(sampler,0);GLES20.glUniform1f(shift,scroll*2f);
                vertices.position(0);GLES20.glEnableVertexAttribArray(pos);GLES20.glVertexAttribPointer(pos,2,GLES20.GL_FLOAT,false,16,vertices);
                vertices.position(2);GLES20.glEnableVertexAttribArray(uv);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,vertices);
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
                GLES20.glDisableVertexAttribArray(pos);GLES20.glDisableVertexAttribArray(uv);
                GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
            }
            if(GLES20.glGetError()!=GLES20.GL_NO_ERROR || !EGLExt.eglPresentationTimeANDROID(display,window,pts) || !EGL14.eglSwapBuffers(display,window))
                throw new IOException("Encoder frame submission failed");
        }
        void close(){
            if(display==EGL14.EGL_NO_DISPLAY)return;
            if(context!=EGL14.EGL_NO_CONTEXT && window!=EGL14.EGL_NO_SURFACE) {
                if(program!=0) GLES20.glDeleteProgram(program);
                if(texture!=0) GLES20.glDeleteTextures(1,new int[]{texture},0);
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
