package com.jarvis.ai;

import android.content.Context;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import androidx.media3.common.*;
import androidx.media3.common.audio.ToInt16PcmAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.effect.*;
import androidx.media3.transformer.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import com.jarvis.ai.LocalFinalVideoService.*;

/** Native Media3 editor: clip timeline, original narration, captions and quiet transition SFX. */
@UnstableApi
final class AndroidLocalFinalExporter implements LocalFinalVideoService.Exporter {
    private final Context ctx;
    private List<Integer> fallbackScenes=Collections.emptyList();
    private Set<Integer> adaptiveScenes=Collections.emptySet();
    private Map<Integer,String> ocrWarnings=Collections.emptyMap();
    private Map<Integer,Sample4SourceTimeline> timelines=Collections.emptyMap();
    @Override public Map<Integer,Sample4SourceTimeline> sourceTimelines(){return timelines;}
    @Override public Map<Integer,String> artworkOcrWarnings(){return ocrWarnings;}
    @Override public Set<Integer> adaptiveArtworkScenes(){return adaptiveScenes;}
    @Override public List<Integer> artworkFallbackScenes(){return fallbackScenes;}
    AndroidLocalFinalExporter(Context c){ctx=c.getApplicationContext();}
    @Override public AudioInfo inspect(File audio)throws IOException{
        MediaExtractor x=new MediaExtractor();
        try{
            x.setDataSource(audio.getAbsolutePath());
            for(int i=0;i<x.getTrackCount();i++){
                MediaFormat f=x.getTrackFormat(i);String mime=f.getString(MediaFormat.KEY_MIME);
                if(mime==null||!mime.startsWith("audio/"))continue;
                long us=f.containsKey(MediaFormat.KEY_DURATION)?f.getLong(MediaFormat.KEY_DURATION):0;
                if(us<=0){
                    MediaMetadataRetriever r=new MediaMetadataRetriever();
                    try{r.setDataSource(audio.getAbsolutePath());us=1000L*Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));}
                    finally{try{r.release();}catch(Exception ignored){}}
                }
                int rate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE),channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                if(us<=0||rate<8000||rate>192000||channels<1||channels>2)throw new IOException("Unsupported voice-over format");
                if(us>30L*60*1000000)throw new IOException("Editor supports narration up to 30 minutes");
                return new AudioInfo(Math.round(us/1000.0),rate,channels);
            }
            throw new IOException("No audio track found");
        }catch(RuntimeException e){throw new IOException("Voice-over metadata could not be read",e);}
        finally{x.release();}
    }
    /** Local audio-only decode feeds compact RMS windows; never touches the original file or mix.
     * A decoder failure falls back to proportional script timing in the service. */
    @Override public Sample4NarrationClock narrationClock(File voice,AudioInfo info,Cancellation cancel)throws Exception{
        MediaExtractor extractor=new MediaExtractor();MediaCodec decoder=null;
        int windows=(int)((info.duration+Sample4NarrationClock.WINDOW_MS-1)/Sample4NarrationClock.WINDOW_MS)+1;
        double[] squares=new double[windows];int[] samples=new int[windows];
        try{
            extractor.setDataSource(voice.getAbsolutePath());
            MediaFormat source=null;
            for(int i=0;i<extractor.getTrackCount();i++){
                MediaFormat candidate=extractor.getTrackFormat(i);
                String mime=candidate.getString(MediaFormat.KEY_MIME);
                if(mime!=null&&mime.startsWith("audio/")){source=candidate;extractor.selectTrack(i);break;}
            }
            if(source==null)return null;
            decoder=MediaCodec.createDecoderByType(source.getString(MediaFormat.KEY_MIME));
            decoder.configure(source,null,null,0);decoder.start();
            int rate=info.rate,channels=info.channels,encoding=AudioFormat.ENCODING_PCM_16BIT;
            MediaCodec.BufferInfo bufferInfo=new MediaCodec.BufferInfo();
            boolean inputDone=false,outputDone=false;long firstPts=Long.MIN_VALUE;
            long deadline=SystemClock.elapsedRealtime()+Math.max(12000L,Math.min(180000L,info.duration+15000L));
            while(!outputDone){
                LocalFinalVideoService.check(cancel);
                if(SystemClock.elapsedRealtime()>deadline)throw new IOException("Narration timing analysis timed out");
                if(!inputDone){
                    int idx=decoder.dequeueInputBuffer(5000);
                    if(idx>=0){
                        ByteBuffer in=decoder.getInputBuffer(idx);
                        if(in==null)throw new IOException("Audio decoder buffer unavailable");
                        in.clear();int size=extractor.readSampleData(in,0);
                        if(size<0){decoder.queueInputBuffer(idx,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputDone=true;}
                        else{decoder.queueInputBuffer(idx,0,size,Math.max(0,extractor.getSampleTime()),0);extractor.advance();}
                    }
                }
                int idx=decoder.dequeueOutputBuffer(bufferInfo,5000);
                if(idx==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat f=decoder.getOutputFormat();rate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    encoding=f.containsKey(MediaFormat.KEY_PCM_ENCODING)?f.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
                    if(rate<=0||channels<1||channels>8||(encoding!=AudioFormat.ENCODING_PCM_16BIT&&encoding!=AudioFormat.ENCODING_PCM_FLOAT))return null;
                }else if(idx>=0){
                    try{
                        ByteBuffer out=decoder.getOutputBuffer(idx);
                        if(out!=null&&bufferInfo.size>0){
                            out.order(ByteOrder.nativeOrder());out.position(bufferInfo.offset);out.limit(bufferInfo.offset+bufferInfo.size);
                            if(firstPts==Long.MIN_VALUE)firstPts=bufferInfo.presentationTimeUs;
                            long baseUs=Math.max(0,bufferInfo.presentationTimeUs-firstPts);
                            int sampleBytes=encoding==AudioFormat.ENCODING_PCM_FLOAT?4:2;
                            int frame=0;
                            while(out.remaining()>=channels*sampleBytes){
                                int window=(int)((baseUs+frame*1000000L/rate)/(Sample4NarrationClock.WINDOW_MS*1000L));
                                if(window>=windows)break;
                                double energy=0;
                                for(int ch=0;ch<channels;ch++){
                                    float v=sampleBytes==4?out.getFloat():out.getShort()/32768f;
                                    if(Float.isFinite(v))energy+=v*v;
                                }
                                squares[window]+=energy/channels;samples[window]++;frame++;
                            }
                        }
                        outputDone=(bufferInfo.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                    }finally{decoder.releaseOutputBuffer(idx,false);}
                }
            }
            float[] levels=new float[windows];int covered=0;
            for(int i=0;i<windows;i++)if(samples[i]>0){levels[i]=(float)Math.sqrt(squares[i]/samples[i]);covered++;}
            if(covered<windows*.8)return null;
            Sample4NarrationClock clock=new Sample4NarrationClock(levels);
            return clock.usable()?clock:null;
        }finally{
            if(decoder!=null){try{decoder.stop();}catch(Exception ignored){}try{decoder.release();}catch(Exception ignored){}}
            extractor.release();
        }
    }
    @Override public boolean usesSample4Pages(){return true;}
    @Override public void exportArtwork(List<File> clips,List<File> artwork,List<String> scripts,File voice,AudioInfo info,
                                      LocalFinalEditPlan plan,File output,Cancellation cancel,Progress progress)throws Exception{
        progress.report("SAMPLE4_PREPARING_SCRIPT_SKETCH_BEATS");
        fallbackScenes=Collections.emptyList();adaptiveScenes=Collections.emptySet();ocrWarnings=Collections.emptyMap();timelines=Collections.emptyMap();
        LocalFinalVideoService.check(cancel);
        progress.report("SAMPLE4_CHECKING_DETAILED_SCRIPT_ILLUSTRATIONS");
        Sample4AdaptiveArtwork.Prepared prepared=Sample4AdaptiveArtwork.prepare(artwork,scripts,plan,cancel);
        adaptiveScenes=prepared.accepted;
        ocrWarnings=prepared.ocrWarnings;timelines=prepared.timelines;
        if(!ocrWarnings.isEmpty())progress.report("SAMPLE4_OCR_ADVISORY_ORIGINAL_ARTWORK_RETAINED_SCENES_"+ocrWarnings.keySet());
        fallbackScenes=Collections.unmodifiableList(new ArrayList<>(new TreeSet<>(prepared.rejected)));
        LocalFinalVideoService.check(cancel);
        for(int i=0;i<plan.scenes.size();i++){
            LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
            Sample4PagePlan.visibleCheckTimes(scene,Sample4MotionPlan.create(scene,scripts.get(i)),timelines.get(scene.number));
        }
        exportInternal(clips,voice,info,plan,output,cancel,progress,scripts,
            new Sample4ArtworkOverlay(plan,artwork,scripts,adaptiveScenes,timelines),LocalFinalVideoService.nativePageSfxCues(plan,scripts,adaptiveScenes,timelines));
    }
    @Override public void export(List<File> clips,File voice,AudioInfo info,LocalFinalEditPlan plan,File output,Cancellation cancel,Progress progress)throws Exception{
        exportInternal(clips,voice,info,plan,output,cancel,progress,Collections.emptyList(),new Captions(plan),LocalFinalVideoService.buildSample4SfxCues(plan));
    }
    private void exportInternal(List<File> clips,File voice,AudioInfo info,LocalFinalEditPlan plan,File output,Cancellation cancel,
                                Progress progress,List<String> scripts,TextureOverlay overlay,List<SoundEffectSynthesizer.SfxCue> cues)throws Exception{
        File sound=File.createTempFile("jarvis-sfx-",".wav",output.getParentFile());
        File clock=null;
        try{
            sfx(sound,plan,info,cancel,cues);
            List<EditedMediaItem> items=new ArrayList<>();
            if(overlay instanceof Sample4ArtworkOverlay){
                // A single image clock yields a stable 30 fps timeline, independent of Flow cadence.
                clock=File.createTempFile("jarvis-clock-",".png",output.getParentFile());
                Bitmap blank=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);
                try(FileOutputStream out=new FileOutputStream(clock)){
                    blank.eraseColor(Color.WHITE);
                    if(!blank.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("Cannot create frame clock");
                }finally{blank.recycle();}
                MediaItem image=new MediaItem.Builder().setUri(Uri.fromFile(clock))
                    .setImageDurationMs(info.duration).build();
                items.add(new EditedMediaItem.Builder(image).setFrameRate(30).build());
            }else for(int i=0;i<clips.size();i++){
                LocalFinalEditPlan.Scene scene=plan.scenes.get(i);
                List<Effect> effects=Arrays.asList(new SpeedChangeEffect(scene.speed()),
                    FrameDropEffect.createDefaultFrameDropEffect(30f),
                    Presentation.createForWidthAndHeight(1920,1080,Presentation.LAYOUT_SCALE_TO_FIT));
                items.add(new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(clips.get(i))))
                    .setRemoveAudio(true).setDurationUs(scene.source*1000L)
                    .setEffects(new Effects(Collections.emptyList(),effects)).build());
            }
            EditedMediaItem narration=new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(voice)))
                .setRemoveVideo(true).setDurationUs(info.duration*1000L)
                .setEffects(new Effects(Collections.singletonList(new ToInt16PcmAudioProcessor()),Collections.emptyList())).build();
            EditedMediaItem effectsTrack=new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(sound)))
                .setRemoveVideo(true).setDurationUs(info.duration*1000L).build();
            Composition composition=new Composition.Builder(new EditedMediaItemSequence.Builder(items).build(),
                new EditedMediaItemSequence.Builder(narration).build(),
                new EditedMediaItemSequence.Builder(effectsTrack).build())
                .setEffects(new Effects(Collections.emptyList(),Collections.singletonList(new OverlayEffect(
                    Collections.<TextureOverlay>singletonList(overlay))))).build();
            if(output.exists()&&!output.delete())throw new IOException("Cannot prepare export file");
            run(composition,output,plan.duration,cancel,progress);
            checkTracks(output,plan.duration);
            if(overlay instanceof Sample4ArtworkOverlay)checkNativeVisuals(output,plan,scripts,timelines,cancel);
        }finally{sound.delete();if(clock!=null)clock.delete();}
    }
    /** Spot-check the encoded result rather than trusting a style metadata flag alone. */
    private static void checkNativeVisuals(File output,LocalFinalEditPlan plan,List<String> scripts,Map<Integer,Sample4SourceTimeline> clocks,Cancellation cancel)throws Exception{
        MediaMetadataRetriever r=new MediaMetadataRetriever();
        try{
            r.setDataSource(output.getAbsolutePath());
            long[] blankTimes={0L,Math.max(0L,plan.duration-35)};
            for(long t:blankTimes){
                LocalFinalVideoService.check(cancel);
                if(darkFraction(r,t)>.0002)throw new IOException("SAMPLE4_ENCODED_VISUAL_CHECK: canvas not blank at "+t+"ms");
            }
            for(LocalFinalEditPlan.Scene scene:plan.scenes){
                LocalFinalVideoService.check(cancel);
                // Check the encoded blank tail of each page, including the final page.
                // 30 fps clock: even a short scene reserves at least 50ms blank.
                long tail=Math.max(scene.start,scene.end-25);
                if(darkFraction(r,tail)>.0002)throw new IOException("SAMPLE4_ENCODED_VISUAL_CHECK: incomplete scroll at Scene "+scene.number);
                Sample4MotionPlan.Page page=Sample4MotionPlan.create(scene,scripts.get(scene.number-1));
                Sample4SourceTimeline clock=clocks.get(scene.number);
                long first=Sample4PagePlan.firstSettledText(scene,page,clock);
                long scroll=Sample4PagePlan.scrollStart(scene);
                List<Long> checks=Sample4PagePlan.visibleCheckTimes(scene,page,clock);
                for(long t:checks){
                    LocalFinalVideoService.check(cancel);
                    if(darkFraction(r,t)<.00008){
                        // Decoder seek results on mobile can land on an adjacent
                        // frame. Recheck only within the same settled, pre-scroll
                        // interval; a truly empty scene still fails.
                        boolean visible=false;
                        long floor=t==checks.get(checks.size()-1)?Sample4PagePlan.lastSettledContent(scene,page,clock):first;
                        for(long retry:new long[]{Sample4PagePlan.frameAtOrBefore(t-1),Sample4PagePlan.frameAtOrAfter(t+1)}){
                            if(retry>=floor&&retry<scroll&&darkFraction(r,retry)>=.00008){visible=true;break;}
                        }
                        if(!visible)throw new IOException("SAMPLE4_ENCODED_VISUAL_CHECK: empty infographic at Scene "+scene.number+" ("+t+"ms; first settled "+first+"ms; scroll "+scroll+"ms)");
                    }
                }
            }
        }finally{try{r.release();}catch(Exception ignored){}}
    }
    private static double darkFraction(MediaMetadataRetriever r,long t)throws IOException{
        Bitmap b=r.getFrameAtTime(t*1000L,MediaMetadataRetriever.OPTION_CLOSEST);
        if(b==null)throw new IOException("Sample 4 encoded frame not readable");
        try{
            int ink=0,count=0;
            for(int y=0;y<b.getHeight();y+=8)for(int x=0;x<b.getWidth();x+=8){
                int c=b.getPixel(x,y);
                if(Math.min(Color.red(c),Math.min(Color.green(c),Color.blue(c)))<170)ink++;
                count++;
            }
            return ink/(double)Math.max(1,count);
        }finally{b.recycle();}
    }
    private static void checkTracks(File f,long duration)throws IOException{
        MediaExtractor x=new MediaExtractor();
        long audioDurationMs=-1L,videoDurationMs=-1L;
        long toleranceMs=Math.max(650L,Math.min(1200L,duration/100L));
        try{
            x.setDataSource(f.getAbsolutePath());
            for(int i=0;i<x.getTrackCount();i++){
                MediaFormat m=x.getTrackFormat(i);String mime=m.getString(MediaFormat.KEY_MIME);
                if(mime==null||(!mime.startsWith("audio/")&&!mime.startsWith("video/")))continue;
                if(!m.containsKey(MediaFormat.KEY_DURATION))
                    throw new IOException("Exported "+mime+" track duration missing");
                long trackMs=m.getLong(MediaFormat.KEY_DURATION)/1000L;
                if(Math.abs(trackMs-duration)>toleranceMs)
                    throw new IOException("Exported "+mime+" track duration mismatch ("+trackMs+"ms vs "+duration+"ms)");
                if(mime.startsWith("audio/")){
                    audioDurationMs=trackMs;
                }else{
                    videoDurationMs=trackMs;
                    int w=m.containsKey(MediaFormat.KEY_WIDTH)?m.getInteger(MediaFormat.KEY_WIDTH):0;
                    int h=m.containsKey(MediaFormat.KEY_HEIGHT)?m.getInteger(MediaFormat.KEY_HEIGHT):0;
                    if(w>0&&h>0&&!Sample4StyleProfile.isAspectRatio16By9(w,h))
                        throw new IOException("Exported video aspect ratio is not 16:9 ("+w+"x"+h+")");
                }
            }
            if(audioDurationMs<0L||videoDurationMs<0L)
                throw new IOException("Missing final audio or video track");
            long avDriftMs=Math.abs(videoDurationMs-audioDurationMs);
            if(avDriftMs>Sample4StyleProfile.MAX_AV_SYNC_DRIFT_MS)
                throw new IOException("A/V sync drift exceeded ("+avDriftMs+"ms; audio="+audioDurationMs+"ms, video="+videoDurationMs+"ms)");
        }finally{x.release();}
    }
    private void run(Composition composition,File output,long duration,Cancellation cancel,Progress progress)throws Exception{
        HandlerThread thread=new HandlerThread("jarvis-local-editor");thread.start();
        Handler handler=new Handler(thread.getLooper());CountDownLatch done=new CountDownLatch(1);
        AtomicReference<Transformer> active=new AtomicReference<>();AtomicReference<Throwable> err=new AtomicReference<>();
        int bitrate=(int)Math.max(850000,Math.min(8000000,230L*1024*1024*8*1000/Math.max(1,duration)-220000));
        Runnable stop=()->{try{Transformer t=active.getAndSet(null);if(t!=null)t.cancel();}
            catch(RuntimeException e){err.compareAndSet(null,e);}finally{done.countDown();}};
        handler.post(()->{
            try{
                if(cancel.cancelled()){done.countDown();return;}
                DefaultEncoderFactory factory=new DefaultEncoderFactory.Builder(ctx)
                    .setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder().setBitrate(bitrate).build())
                    .setEnableFallback(true).build();
                Transformer t=new Transformer.Builder(ctx).setLooper(thread.getLooper()).setEncoderFactory(factory)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC).setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(new Transformer.Listener(){
                        @Override public void onCompleted(Composition c,ExportResult r){active.set(null);done.countDown();}
                        @Override public void onError(Composition c,ExportResult r,ExportException e){err.set(e);active.set(null);done.countDown();}
                    }).build();
                active.set(t);t.start(composition,output.getAbsolutePath());
                handler.post(new Runnable(){int last=-1;@Override public void run(){
                    if(done.getCount()==0||active.get()!=t)return;
                    try{ProgressHolder holder=new ProgressHolder();if(t.getProgress(holder)==Transformer.PROGRESS_STATE_AVAILABLE&&last!=holder.progress){
                        last=holder.progress;progress.report("EDITING_1080P_"+last+"_PERCENT");}}catch(RuntimeException ignored){}
                    handler.postDelayed(this,750);
                }});
            }catch(RuntimeException|LinkageError e){err.set(e);stop.run();}
        });
        try{
            long deadline=SystemClock.elapsedRealtime()+Math.max(180000L,Math.min(1800000L,duration*8+120000));
            while(!done.await(500,TimeUnit.MILLISECONDS)){
                if(cancel.cancelled()){handler.post(stop);break;}
                if(SystemClock.elapsedRealtime()>=deadline){err.compareAndSet(null,new IOException("Editor timed out"));handler.post(stop);break;}
            }
            if(done.getCount()!=0&&!done.await(20,TimeUnit.SECONDS))throw new IOException("Editor cancellation timed out");
            LocalFinalVideoService.check(cancel);
            if(err.get()!=null)throw new IOException("Local encoding: "+err.get().getMessage(),err.get());
            if(!output.isFile()||output.length()==0)throw new IOException("No MP4 written");
        }catch(InterruptedException e){
            handler.post(stop);try{done.await(20,TimeUnit.SECONDS);}catch(InterruptedException ignored){}throw e;
        }finally{handler.removeCallbacksAndMessages(null);thread.quitSafely();}
    }
    /** Android text shaping preserves Hindi Unicode, not generative text. */
    private static final class Captions extends BitmapOverlay{
        final LocalFinalEditPlan p;Bitmap b;LocalFinalEditPlan.Cue previous;
        Captions(LocalFinalEditPlan p){this.p=p;}
        @Override public Bitmap getBitmap(long timeUs){
            LocalFinalEditPlan.Cue cue=p.cueAt(timeUs/1000L);
            if(b!=null&&cue==previous)return b;
            if(b==null)b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.TRANSPARENT);previous=cue;if(cue==null)return b;
            Canvas canvas=new Canvas(b);TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));paint.setColor(Color.WHITE);
            StaticLayout layout=null;
            for(int size=54;size>=26;size-=4){
                paint.setTextSize(size);layout=StaticLayout.Builder.obtain(cue.text,0,cue.text.length(),paint,1640)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build();
                if(layout.getLineCount()<=2)break;
            }
            float bottom=1028,top=bottom-layout.getHeight()-28;
            Paint bg=new Paint(Paint.ANTI_ALIAS_FLAG);bg.setColor(0xd9172030);
            canvas.drawRoundRect(108,top,1812,bottom,22,22,bg);
            canvas.save();canvas.translate(140,top+14);layout.draw(canvas);canvas.restore();return b;
        }
        @Override public void release()throws VideoFrameProcessingException{
            try{super.release();}finally{if(b!=null){b.recycle();b=null;}}
        }
    }
    /**
     * Builds the Sample 4 SFX-only WAV track (zero background music) at exact 15% volume using
     * SOFT_POP, CLICK, WHOOSH, and SWIPE cues aligned to progressive reveals and scene transitions.
     */
    private static void sfx(File f,LocalFinalEditPlan p,AudioInfo a,Cancellation cancel,List<SoundEffectSynthesizer.SfxCue> cues)throws Exception{
        long count=Math.round(a.duration*a.rate/1000.0),bytes=count*2L*a.channels;
        if(bytes>Integer.MAX_VALUE-44)throw new IOException("SFX timeline too long");
        float[] popWave=SoundEffectSynthesizer.synthesize(Sample4StyleProfile.SfxType.SOFT_POP,a.rate);
        float[] clickWave=SoundEffectSynthesizer.synthesize(Sample4StyleProfile.SfxType.CLICK,a.rate);
        float[] whooshWave=SoundEffectSynthesizer.synthesize(Sample4StyleProfile.SfxType.WHOOSH,a.rate);
        float[] swipeWave=SoundEffectSynthesizer.synthesize(Sample4StyleProfile.SfxType.SWIPE,a.rate);
        final class ActiveCue {
            final long start,end;final float[] wave;final float gain;
            ActiveCue(long s,float[] w,float g){start=s;wave=w;gain=g;end=s+w.length;}
        }
        List<ActiveCue> timeline=new ArrayList<>(cues.size());
        for(SoundEffectSynthesizer.SfxCue cue:cues){
            if(cue==null)continue;
            float[] wave;
            switch(cue.type){
                case CLICK:wave=clickWave;break;
                case WHOOSH:wave=whooshWave;break;
                case SWIPE:wave=swipeWave;break;
                case SOFT_POP:default:wave=popWave;break;
            }
            long startSample=Math.max(0L,Math.round(cue.timestampMs*a.rate/1000.0));
            if(startSample<count)timeline.add(new ActiveCue(startSample,wave,cue.volumeRatio));
        }
        try(OutputStream o=new BufferedOutputStream(new FileOutputStream(f),65536)){
            o.write(new byte[]{'R','I','F','F'});le32(o,(int)(36+bytes));o.write(new byte[]{'W','A','V','E','f','m','t',' '});
            le32(o,16);le16(o,1);le16(o,a.channels);le32(o,a.rate);le32(o,a.rate*2*a.channels);le16(o,2*a.channels);le16(o,16);
            o.write(new byte[]{'d','a','t','a'});le32(o,(int)bytes);
            int firstActive=0,at=0;byte[] block=new byte[16384];
            for(long n=0;n<count;n++){
                if((n&8191)==0)LocalFinalVideoService.check(cancel);
                while(firstActive<timeline.size()&&timeline.get(firstActive).end<=n)firstActive++;
                float sample=0f;
                for(int k=firstActive;k<timeline.size();k++){
                    ActiveCue ac=timeline.get(k);
                    if(ac.start>n)break;
                    if(n<ac.end)sample+=ac.wave[(int)(n-ac.start)]*ac.gain;
                }
                if(sample>0.98f)sample=0.98f+(float)Math.tanh((sample-0.98f)*2f)*0.02f;
                else if(sample<-0.98f)sample=-0.98f+(float)Math.tanh((sample+0.98f)*2f)*0.02f;
                int v=Math.round(Math.max(-1f,Math.min(1f,sample))*32767f);
                for(int ch=0;ch<a.channels;ch++){block[at++]=(byte)v;block[at++]=(byte)(v>>8);if(at==block.length){o.write(block);at=0;}}
            }
            if(at>0)o.write(block,0,at);
        }
    }
    private static void le16(OutputStream o,int x)throws IOException{o.write(x&255);o.write(x>>>8&255);}
    private static void le32(OutputStream o,int x)throws IOException{le16(o,x);le16(o,x>>>16);}
}




