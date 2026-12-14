package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class MetaAiSendButtonDetectionTest {

    @Test
    public void findsUnlabelledSendIconAtBottomRightOfComposer() {
        UiElementInfo composer = new UiElementInfo(
            "meta:id/prompt", "android.widget.EditText", "", "", "Message",
            true, true, false, true, 80, 900, 900, 980
        );
        UiElementInfo sendIcon = new UiElementInfo(
            "", "android.widget.ImageButton", "", "", "",
            true, false, false, true, 920, 920, 980, 980
        );

        UiElementInfo found = UiCheckHelper.findEnabledSendButtonForComposer(
            Arrays.asList(composer, sendIcon), composer
        );

        assertSame(sendIcon, found);
    }

    @Test
    public void prefersExplicitSendLabelOverGeometricIcon() {
        UiElementInfo composer = new UiElementInfo(
            "meta:id/prompt", "android.widget.EditText", "", "", "Message",
            true, true, false, true, 80, 900, 900, 980
        );
        UiElementInfo icon = new UiElementInfo(
            "", "android.widget.ImageButton", "", "", "",
            true, false, false, true, 920, 920, 980, 980
        );
        UiElementInfo send = new UiElementInfo(
            "meta:id/send", "android.widget.Button", "Send", "Send", "",
            true, false, false, true, 920, 920, 980, 980
        );

        assertSame(
            send,
            UiCheckHelper.findEnabledSendButtonForComposer(
                Arrays.asList(composer, icon, send), composer
            )
        );
    }

    @Test
    public void doesNotMistakeMetaResponsePlaceholderOrMicrophoneForSend() {
        UiElementInfo composer = new UiElementInfo(
            "meta:id/prompt", "android.widget.EditText", "", "", "Message",
            true, true, false, true, 80, 900, 900, 980
        );
        UiElementInfo status = new UiElementInfo(
            "", "android.widget.TextView", "", "Generating a response", "",
            false, false, false, true, 300, 920, 700, 960
        );
        UiElementInfo mic = new UiElementInfo(
            "", "android.widget.ImageButton", "Microphone", "", "",
            true, false, false, true, 920, 920, 980, 980
        );

        assertNull(
            UiCheckHelper.findEnabledSendButtonForComposer(
                Arrays.asList(composer, status, mic), composer
            )
        );
    }

    @Test
    public void returnsNullWhenComposerBoundsAreUnavailable() {
        UiElementInfo composer = new UiElementInfo(
            "meta:id/prompt", "android.widget.EditText", "", "", "Message",
            true, true, false, true
        );
        UiElementInfo icon = new UiElementInfo(
            "", "android.widget.ImageButton", "", "", "",
            true, false, false, true, 920, 920, 980, 980
        );

        assertNull(UiCheckHelper.findEnabledSendButtonForComposer(
            Collections.singletonList(icon), composer
        ));
    }
}
