package com.soundcircle

import com.soundcircle.host.HostSession
import com.soundcircle.listener.ListenerSession
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Process-wide handles to the running session. The foreground services own the
 * session lifetime; the UI just observes these.
 */
object Sessions {
    val host = MutableStateFlow<HostSession?>(null)
    val listener = MutableStateFlow<ListenerSession?>(null)
}
