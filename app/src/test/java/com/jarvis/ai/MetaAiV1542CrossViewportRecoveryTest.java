package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import com.jarvis.ai.AutomationDriver.UiElementInfo;

public class MetaAiV1542CrossViewportRecoveryTest {
    private static final String P1="Create a professional text-free editorial infographic illustration showing two people making a connection in five minutes.";
    private static final String P2="Create a professional text-free editorial infographic illustration showing interview selection, business negotiation and personal identity.";
    private static final String P3="Create a professional text-free editorial infographic illustration showing clear communication and confidence on stage.";
    private static final String RESPONSE="Your illustration is ready with four clear panels showing the benefits of effective communication in daily professional life.";
    private static final List<String> PROMPTS=Arrays.asList(P1,P2,P3);

    private static UiElementInfo node(String id,String desc,boolean clickable,boolean editable,boolean scrollable,
                              int l,int t,int r,int b) {
        return new UiElementInfo(id,"android.view.View",desc,"",editable?"Reply…":"",
            clickable,editable,scrollable,true,l,t,r,b);
    }
    private static UiElementInfo text(String full,int l,int t,int r,int b) {
        return new UiElementInfo("","android.view.View",full.substring(0,Math.min(60,full.length()))+"...","","",
            false,false,false,true,l,t,r,b,false,null,false,false,"",MetaAiMessageReadback.capture(null,full),false);
    }
    private static UiElementInfo card(int t,int b) {
        return node("com.facebook.stella:id/conversation_media_item_0_0","",true,false,false,40,t,1040,b);
    }
    private static List<UiElementInfo> chat(UiElementInfo... nodes) {
        ArrayList<UiElementInfo> all=new ArrayList<>();
        all.add(node("com.facebook.stella:id/conversation_history_list","",false,false,true,0,120,1080,1300));
        all.addAll(Arrays.asList(nodes));
        all.add(new UiElementInfo("reply","android.widget.EditText","Reply…","","Reply…",
            true,true,false,true,40,1300,1040,1450));
        return all;
    }
    private static List<UiElementInfo> initial() {
        return chat(text(P2,160,150,1040,420),text(RESPONSE,40,480,1040,600));
    }
    @Test public void exactPromptThenOverlappingResponseAllowsCorrectCardAfterAnchorScrollsOffscreen() {
        MetaAiRecoveryEngineV2 cursor=MetaAiRecoveryEngineV2.begin(initial(),PROMPTS,1);
        assertNotNull(cursor);assertNull(cursor.card());
        UiElementInfo image=card(640,1180);
        assertTrue(cursor.advance(chat(text(RESPONSE,40,120,1040,240),image)));
        assertSame(image,cursor.card());
    }
    @Test public void genericMediaIdAndSharedPrefixCannotBridgeUnrelatedViewport() {
        MetaAiRecoveryEngineV2 cursor=MetaAiRecoveryEngineV2.begin(initial(),PROMPTS,1);
        assertNotNull(cursor);
        assertFalse(cursor.advance(chat(card(640,1180))));
        assertNull(cursor.card());
        assertEquals("VIEWPORT_OVERLAP_NOT_PROVEN",cursor.status());
        assertNull(MetaAiRecoveryEngineV2.begin(chat(text(P2.substring(0,65)+"…",160,150,1040,420),
            card(640,1180)),PROMPTS,1));
    }
    @Test public void subsequentOutgoingTurnBoundsTheResponseEvenWhenExactIsOffscreen() {
        MetaAiRecoveryEngineV2 cursor=MetaAiRecoveryEngineV2.begin(initial(),PROMPTS,1);
        assertNotNull(cursor);
        assertTrue(cursor.advance(chat(text(RESPONSE,40,120,1040,240),
            text(P3,160,300,1040,550),card(640,1180))));
        assertNull(cursor.card());
    }
    @Test public void multipleDistinctCardsAreAmbiguous() {
        MetaAiRecoveryEngineV2 cursor=MetaAiRecoveryEngineV2.begin(initial(),PROMPTS,1);
        assertNotNull(cursor);
        assertTrue(cursor.advance(chat(text(RESPONSE,40,120,1040,240),card(270,650),card(700,1180))));
        assertNull(cursor.card());
    }
    @Test public void staleOrBackwardViewportCannotBeUsedAsForwardEvidence() {
        MetaAiRecoveryEngineV2 cursor=MetaAiRecoveryEngineV2.begin(initial(),PROMPTS,1);
        assertNotNull(cursor);
        assertFalse(cursor.advance(initial()));
        assertNull(cursor.card());
        cursor=MetaAiRecoveryEngineV2.begin(initial(),PROMPTS,1);
        assertFalse(cursor.advance(chat(text(RESPONSE,40,580,1040,700),card(750,1250))));
        assertNull(cursor.card());
    }
    @Test public void exactCurrentFingerprintCanBeRevalidatedWhenStillVisibleAfterScroll() {
        MetaAiRecoveryEngineV2 cursor=MetaAiRecoveryEngineV2.begin(
            chat(text(P2,160,300,1040,1100)),PROMPTS,1);
        assertNotNull(cursor);
        UiElementInfo image=card(730,1250);
        assertTrue(cursor.advance(chat(text(P2,160,120,1040,710),image)));
        assertSame(image,cursor.card());
    }
    @Test public void sameScenePromptInEarlierTurnDoesNotBindCardBelowDifferentScene() {
        MetaAiRecoveryEngineV2 cursor=MetaAiRecoveryEngineV2.begin(
            chat(text(P2,160,150,1040,420),text(P3,160,450,1040,650),card(700,1220)),PROMPTS,1);
        assertNotNull(cursor);
        assertNull(cursor.card());
    }
}
