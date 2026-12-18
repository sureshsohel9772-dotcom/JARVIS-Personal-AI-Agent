package com.jarvis.ai;

import org.junit.Test;
import static org.junit.Assert.*;

public class ChatGptClipboardFocusLeaseTest {
    @Test public void manualDashboardSwitchDoesNotAuthorizeRecovery() {
        ChatGptClipboardFocusLease lease = new ChatGptClipboardFocusLease();
        assertFalse(lease.active(1000));
        assertFalse(lease.consume(1000));
    }

    @Test public void clipboardFocusAllowsOnlyOneRestore() {
        ChatGptClipboardFocusLease lease = new ChatGptClipboardFocusLease();
        lease.record(1000);
        assertTrue(lease.active(2000));
        assertTrue(lease.consume(2000));
        assertFalse(lease.consume(2100));
    }

    @Test public void oldClipboardFocusCannotAuthorizeRecovery() {
        ChatGptClipboardFocusLease lease = new ChatGptClipboardFocusLease();
        lease.record(1000);
        assertFalse(lease.consume(11001));
        lease.record(12000);
        lease.clear();
        assertFalse(lease.consume(12001));
    }
}
