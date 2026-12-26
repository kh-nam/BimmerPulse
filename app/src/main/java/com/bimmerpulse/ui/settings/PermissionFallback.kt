package com.bimmerpulse.ui.settings

/** A refusal that comes back faster than this was not shown to the user: the system no longer asks. */
const val NO_PAGE_SHOWN_MS = 500L

/**
 * After a permission request came back: true if the app info has to be opened, because the system refused at once
 * without showing its page. [waitedMs] is the time from the request to its result.
 */
fun shouldOpenAppInfo(granted: Boolean, waitedMs: Long): Boolean = !granted && waitedMs < NO_PAGE_SHOWN_MS
