package com.clotube.desktop.chat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WatchPartyChatNotificationGatingTest {

    @Test
    fun notifiesWhenAppUnfocusedOrDrawerClosed() {
        // App active + drawer open -> user is actively reading chat, stay silent.
        assertFalse(
            WatchPartyChatManager.shouldNotifyIncomingMessage(
                senderPeerId = "p_2",
                myPeerId = "p_1",
                isDrawerOpen = true,
                isAppActive = true
            )
        )

        // App off-focus / minimized + drawer open -> notify (play sound & bump unread).
        assertTrue(
            WatchPartyChatManager.shouldNotifyIncomingMessage(
                senderPeerId = "p_2",
                myPeerId = "p_1",
                isDrawerOpen = true,
                isAppActive = false
            )
        )

        // App active + drawer closed -> notify.
        assertTrue(
            WatchPartyChatManager.shouldNotifyIncomingMessage(
                senderPeerId = "p_2",
                myPeerId = "p_1",
                isDrawerOpen = false,
                isAppActive = true
            )
        )

        // App off-focus + drawer closed -> notify.
        assertTrue(
            WatchPartyChatManager.shouldNotifyIncomingMessage(
                senderPeerId = "p_2",
                myPeerId = "p_1",
                isDrawerOpen = false,
                isAppActive = false
            )
        )

        // Never notify for own messages even when off-focus and drawer closed.
        assertFalse(
            WatchPartyChatManager.shouldNotifyIncomingMessage(
                senderPeerId = "p_1",
                myPeerId = "p_1",
                isDrawerOpen = false,
                isAppActive = false
            )
        )
    }
}
