package com.sal7one.heartheditor

/** Main-thread lifetime of a visible editor, shared across fold and rotation recreations. */
internal class CraftPlaybackHost {
    class Session

    var session: Session? = null
        private set

    fun onStart() {
        if (session == null) session = Session()
    }

    fun onStop(changingConfigurations: Boolean) {
        if (!changingConfigurations) session = null
    }

    // A pending seek may finish after a quick background/foreground round trip.
    fun canPlay(requested: Session? = session): Boolean = requested != null && requested === session
}
