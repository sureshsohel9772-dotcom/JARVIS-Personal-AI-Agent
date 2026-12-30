package com.jarvis.ai;

/** Resume routing must distinguish a Meta AI image editor from its
 * verified chat. No image association or Send authorization comes from
 * the editor; a close is only navigation back to the verified chat. */
final class WhatsAppResumeOpenPolicy {
    private WhatsAppResumeOpenPolicy(){}
    static boolean mayProbeEditor(boolean authorized,boolean metaHeader,
                                  boolean noComposer,boolean returned,boolean entryAlreadyTapped){
        return authorized&&metaHeader&&noComposer&&!returned&&!entryAlreadyTapped;
    }
    static boolean mayAcceptChat(boolean metaHeader,boolean explicitEditHeader,boolean badge){
        return metaHeader&&!explicitEditHeader&&badge;
    }
    static boolean mayOpenHome(boolean metaHeader,boolean explicitEditHeader,boolean returned,boolean tapped){
        return !metaHeader&&!explicitEditHeader&&!returned&&!tapped;
    }
    static boolean mayClose(boolean authorized,boolean sameWindow,boolean noComposer,
                            boolean firstIdentity,boolean secondIdentity,boolean sameArtwork,
                            boolean sameLayout,boolean fresh){
        return authorized&&sameWindow&&noComposer&&firstIdentity&&secondIdentity
            &&sameArtwork&&sameLayout&&fresh;
    }
}
