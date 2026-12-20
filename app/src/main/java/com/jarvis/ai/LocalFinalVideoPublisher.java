package com.jarvis.ai;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.io.*;
import java.security.MessageDigest;
import java.util.Locale;

/** Export verified final to Gallery using scoped storage. */
final class LocalFinalVideoPublisher {
    static final String FOLDER="Movies/JARVIS/";
    private final ContentResolver resolver;
    LocalFinalVideoPublisher(Context c){resolver=c.getContentResolver();}
    String publish(File source,String name,String sha,LocalFinalVideoService.Cancellation cancel)throws Exception{
        if(Build.VERSION.SDK_INT<29)throw new IOException("Gallery export requires Android 10+");
        if(!name.matches("JARVIS_Final_[a-fA-F0-9-]+\\.mp4"))throw new IOException("Invalid output name");
        Uri collection=MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        // Reuse an identical prior publication instead of creating duplicates on Resume.
        try(Cursor c=resolver.query(collection,new String[]{MediaStore.Video.Media._ID,MediaStore.Video.Media.IS_PENDING},
            MediaStore.Video.Media.DISPLAY_NAME+"=? AND "+MediaStore.Video.Media.RELATIVE_PATH+"=?",new String[]{name,FOLDER},null)){
            if(c!=null)while(c.moveToNext()){
                LocalFinalVideoService.check(cancel);Uri uri=ContentUris.withAppendedId(collection,c.getLong(0));
                try{if(sha.equalsIgnoreCase(hash(uri,cancel))){if(c.getInt(1)!=0)visible(uri);return uri.toString();}}
                catch(IOException|SecurityException ignored){}
            }
        }
        LocalFinalVideoService.check(cancel);
        ContentValues v=new ContentValues();v.put(MediaStore.Video.Media.DISPLAY_NAME,name);v.put(MediaStore.Video.Media.MIME_TYPE,"video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH,FOLDER);v.put(MediaStore.Video.Media.IS_PENDING,1);
        Uri uri=resolver.insert(collection,v);if(uri==null)throw new IOException("Gallery insert failed");
        boolean success=false;
        try{
            try(InputStream in=new FileInputStream(source);OutputStream out=resolver.openOutputStream(uri,"w")){
                if(out==null)throw new IOException("Gallery output unavailable");
                byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){LocalFinalVideoService.check(cancel);out.write(b,0,n);}
            }
            if(!sha.equalsIgnoreCase(hash(uri,cancel)))throw new IOException("Gallery SHA-256 mismatch");
            LocalFinalVideoService.check(cancel);visible(uri);success=true;return uri.toString();
        }finally{if(!success)try{resolver.delete(uri,null,null);}catch(RuntimeException ignored){}}
    }
    private void visible(Uri u)throws IOException{
        ContentValues v=new ContentValues();v.put(MediaStore.Video.Media.IS_PENDING,0);
        if(resolver.update(u,v,null,null)<=0)throw new IOException("Gallery publication failed");
    }
    private String hash(Uri uri,LocalFinalVideoService.Cancellation cancel)throws Exception{
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try(InputStream in=resolver.openInputStream(uri)){
            if(in==null)throw new IOException("Gallery video unreadable");
            byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){LocalFinalVideoService.check(cancel);d.update(b,0,n);}
        }
        StringBuilder s=new StringBuilder();for(byte b:d.digest())s.append(String.format(Locale.US,"%02x",b&255));return s.toString();
    }
}
