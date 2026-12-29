package com.jarvis.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import org.json.JSONObject;
import org.json.JSONException;

/** Internal native Meta AI readback. No full message text leaves the accessibility
 * service: compare length and SHA-256 of complete normalized text before preview
 * truncation. A genuine UI ellipsis can identify a candidate, never a submission. */
final class MetaAiMessageReadback {
    private static final int MAX_CHARS=32768;
    private static final ThreadLocal<IdentityHashMap<String, PreparedPrompt>> MATCH_SESSION = new ThreadLocal<>();

    static void beginMatchSession() { MATCH_SESSION.set(new IdentityHashMap<>()); }
    static void endMatchSession() { MATCH_SESSION.remove(); }

    private static PreparedPrompt prepared(String expected) {
        IdentityHashMap<String, PreparedPrompt> cache = MATCH_SESSION.get();
        if (cache == null) return new PreparedPrompt(expected);
        PreparedPrompt hit = cache.get(expected);
        if (hit != null) return hit;
        PreparedPrompt fresh = new PreparedPrompt(expected);
        if (cache.size() < 512) cache.put(expected, fresh);
        return fresh;
    }

    private static final class PreparedPrompt {
        final String normalized;
        private final Map<Integer,String> hashes = new HashMap<>();
        PreparedPrompt(String source) { normalized = normalize(source); }
        String hash(int length) {
            String h = hashes.get(length);
            if (h == null) {
                h = sha256(normalized.substring(0, length));
                if (hashes.size() < 128) hashes.put(length, h);
            }
            return h;
        }
    }

    final Entry text;
    final Entry description;

    private MetaAiMessageReadback(Entry text, Entry description) {
        this.text=text;
        this.description=description;
    }

    static MetaAiMessageReadback capture(CharSequence text, CharSequence description) {
        Entry t=Entry.capture(text), d=Entry.capture(description);
        return t==null && d==null ? null : new MetaAiMessageReadback(t,d);
    }

    boolean matchesExact(String expected) {
        PreparedPrompt p=prepared(expected);
        int len=p.normalized.length();
        if (len<18 || len>MAX_CHARS) return false;
        if ((text==null||text.length!=len) && (description==null||description.length!=len)) return false;
        String hash=p.hash(len);
        return (text!=null && text.exact(len,hash))
            || (description!=null && description.exact(len,hash));
    }

    boolean matchesPrefix(String expected) {
        // Most nodes are controls, not scene messages. Avoid normalizing a
        // 2,000-character prompt for short toolbar/placeholder labels.
        if ((text==null || text.prefixLength<40) && (description==null || description.prefixLength<40)) return false;
        PreparedPrompt p=prepared(expected);
        return (text!=null && text.prefix(p)) || (description!=null && description.prefix(p));
    }

    boolean hasActualEllipsis() {
        return (text!=null && text.ellipsis) || (description!=null && description.ellipsis);
    }
    boolean hasText() {
        return text != null;
    }
    boolean hasDescription() {
        return description != null;
    }
    boolean hasTextEllipsis() {
        return text != null && text.ellipsis;
    }
    boolean hasDescriptionEllipsis() {
        return description != null && description.ellipsis;
    }
    int textLength() {
        return text == null ? 0 : text.length;
    }
    int descriptionLength() {
        return description == null ? 0 : description.length;
    }
    int length() {
        return Math.max(text==null?0:text.length,description==null?0:description.length);
    }

    /** Stable internal fingerprint for distinguishing otherwise identical sanitized viewport previews. */
    String viewportIdentity() {
        return (text==null?"":text.length+":"+text.sha)+"|"+(description==null?"":description.length+":"+description.sha);
    }

    boolean sameIdentity(MetaAiMessageReadback other) {
        return other!=null && ((text!=null && (text.same(other.text)||text.same(other.description)))
            || (description!=null && (description.same(other.text)||description.same(other.description))));
    }

    void writeTo(JSONObject item) throws JSONException {
        JSONObject data=new JSONObject();
        if (text!=null) data.put("text",text.toJson());
        if (description!=null) data.put("description",description.toJson());
        item.put("metaAiMessageReadback",data);
    }

    static MetaAiMessageReadback fromJson(JSONObject item) {
        JSONObject data=item.optJSONObject("metaAiMessageReadback");
        if (data==null) return null;
        Entry t=Entry.fromJson(data.optJSONObject("text")),d=Entry.fromJson(data.optJSONObject("description"));
        return t==null && d==null?null:new MetaAiMessageReadback(t,d);
    }

    private static String normalize(CharSequence text) {
        return text==null?"":text.toString().replace('\u00a0',' ').replace('\u202f',' ').trim().replaceAll("\\s+"," ");
    }

    private static String sha256(String text) {
        try {
            byte[] bytes=MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex=new StringBuilder(64);
            for(byte b:bytes){hex.append(Character.forDigit((b&255)>>>4,16));hex.append(Character.forDigit(b&15,16));}
            return hex.toString();
        } catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable",e);}
    }

    private static final class Entry {
        final int length,prefixLength;
        final String sha,prefixSha;
        final boolean ellipsis;
        Entry(int length,String sha,int prefixLength,String prefixSha,boolean ellipsis) {
            this.length=length;this.sha=sha;this.prefixLength=prefixLength;
            this.prefixSha=prefixSha;this.ellipsis=ellipsis;
        }
        static Entry capture(CharSequence value) {
            if(value==null || value.length()>MAX_CHARS)return null;
            String full=normalize(value);
            if(full.length()<18)return null;
            boolean ellipsis=full.endsWith("...")||full.endsWith("…");
            String prefix=ellipsis?full.substring(0,full.length()-(full.endsWith("...")?3:1)).trim():full;
            return new Entry(full.length(),sha256(full),prefix.length(),sha256(prefix),ellipsis);
        }
        boolean exact(int len,String hash){return length==len && sha.equals(hash);}
        boolean prefix(PreparedPrompt expected){return prefixLength>=40 && prefixLength<expected.normalized.length()
            && prefixSha.equals(expected.hash(prefixLength));}
        boolean same(Entry other){return other!=null && prefixLength>=40 && length==other.length && sha.equals(other.sha);}
        JSONObject toJson()throws JSONException{return new JSONObject().put("length",length)
            .put("sha",sha).put("prefixLength",prefixLength).put("prefixSha",prefixSha).put("ellipsis",ellipsis);}
        static Entry fromJson(JSONObject j) {
            if(j==null)return null;
            int len=j.optInt("length",-1),pre=j.optInt("prefixLength",-1);
            String hash=j.optString("sha",""),ph=j.optString("prefixSha","");
            if(len<18||len>MAX_CHARS||pre<0||pre>len||!hash.matches("[0-9a-f]{64}")||!ph.matches("[0-9a-f]{64}"))return null;
            return new Entry(len,hash,pre,ph,j.optBoolean("ellipsis",false));
        }
    }
}
