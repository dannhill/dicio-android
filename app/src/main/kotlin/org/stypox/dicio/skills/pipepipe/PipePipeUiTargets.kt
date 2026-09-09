package org.stypox.dicio.skills.pipepipe

/**
 * Pure (Android-free) description of the PipePipe UI elements the accessibility automation needs to
 * find. Kept separate from [org.stypox.dicio.accessibility.DicioAccessibilityService] so that the
 * matching rules can be unit tested without a device.
 *
 * The identifiers and labels below come from the PipePipe sources
 * (`InfinityLoop1308/PipePipeClient`):
 * - `res/layout/playlist_control.xml` defines `playlist_ctrl_play_all_button` and
 *   `playlist_ctrl_play_bg_button`, and it is `include`d only by `res/layout/fragment_feed.xml`,
 *   i.e. only the *feed* screen has them, not the subscriptions (channel list) screen.
 * - the main page tabs are icon-only, with the tab name set as content description
 *   (`MainFragment.setContentDescription(tab.getTabName(...))`), so labels have to be matched
 *   against both text and content description.
 */
object PipePipeUiTargets {

    /** "Play all": starts the feed in the video player. */
    const val PLAY_ALL_ID = "playlist_ctrl_play_all_button"

    /** "Background": starts the feed as audio-only background playback. */
    const val PLAY_BACKGROUND_ID = "playlist_ctrl_play_bg_button"

    /**
     * A view id that only exists on the feed screen (`res/layout/fragment_feed.xml`), used to tell
     * whether navigation succeeded even while the feed is still loading and the play controls are
     * therefore still absent from the accessibility tree.
     *
     * It is also the header that reloads the subscriptions when clicked
     * (`FeedFragment`: `refreshRootView.setOnClickListener { reloadContent() }`), and it is hidden
     * while a reload is running.
     */
    const val FEED_MARKER_ID = "refresh_root_view"

    /** Shown while the feed is being reloaded, i.e. while [FEED_MARKER_ID] is hidden. */
    const val LOADING_ID = "loading_progress_text"

    /** The list of results of a search (`res/layout/fragment_search.xml`). */
    const val ITEMS_LIST_ID = "items_list"

    /**
     * The title of a video row. Only `res/layout/list_stream_item.xml` has it: channel and playlist
     * results use `itemTitleView` instead, so this is what tells videos apart from the other kinds
     * of search results.
     */
    const val STREAM_TITLE_ID = "itemVideoTitleView"

    /**
     * Labels of the feed screen ("What's New"), which is the only screen holding the play buttons.
     * These are the exact `fragment_feed_title` strings of PipePipe, plus apostrophe variants:
     * looser substrings are deliberately avoided, since they would also match video titles in the
     * feed itself and a wrong click opens a random video.
     */
    val FEED_LABELS = listOf(
        "Cosa c'è di nuovo",
        "Cosa c\u2019è di nuovo",
        "What's New",
        "What\u2019s New",
    )

    /** Labels of the subscriptions screen, i.e. the list of subscribed channels. */
    val SUBSCRIPTIONS_LABELS = listOf(
        "Iscrizioni",
        "Subscriptions",
    )

    /** Labels of the "all channels" feed group card shown inside the subscriptions screen. */
    val ALL_GROUP_LABELS = listOf(
        "Tutti",
        "All",
    )

    /** Labels of the play-all button, used when the view id lookup does not find anything. */
    val PLAY_ALL_LABELS = listOf(
        "Riproduci tutto",
        "Play All",
    )

    /** Labels of the background play button. */
    val PLAY_BACKGROUND_LABELS = listOf(
        "Sfondo",
        "Background",
    )

    /**
     * Entries of the dialog opened by long pressing a result. They are matched exactly, because
     * "Metti in coda" is a prefix of "Metti in coda il prossimo" and a containment match would
     * happily pick the wrong one.
     */
    val ENQUEUE_ENTRY_LABELS = listOf(
        "Metti in coda",
        "Enqueue",
        "Accoda",
    )

    /**
     * Starts playing one result right away, whether or not a player is already open. A plain tap
     * on the result would instead depend on PipePipe's autoplay preference.
     */
    val PLAY_BACKGROUND_ENTRY_LABELS = listOf(
        "Inizia la riproduzione in background",
        "Start playing in the background",
        "Riproduci in background",
        "Start here on background",
    )

    /** Labels of the toolbar button that opens the navigation drawer. */
    val DRAWER_LABELS = listOf(
        "Apri il pannello di navigazione",
        "Open navigation drawer",
        "Naviga verso l'alto",
        "Navigate up",
    )

    /**
     * Whether [viewIdResourceName] (a fully qualified `package:id/name`, as reported by
     * `AccessibilityNodeInfo.getViewIdResourceName()`) refers to the resource called [idName].
     *
     * Only the `:id/name` suffix is compared: the resource package of an APK may be either the
     * `applicationId` (`InfinityLoop1309.NewPipeEnhanced`) or the namespace the sources are
     * compiled against (`org.schabi.newpipe`), and hardcoding either of the two would silently
     * break the lookup.
     */
    fun matchesViewId(viewIdResourceName: String?, idName: String): Boolean =
        viewIdResourceName != null && viewIdResourceName.endsWith(":id/$idName")

    /**
     * Whether a node whose text is [text] and whose content description is [contentDescription]
     * matches any of the given [candidates]. The comparison mimics
     * `AccessibilityNodeInfo.findAccessibilityNodeInfosByText`: case insensitive containment.
     */
    fun matchesLabel(
        text: CharSequence?,
        contentDescription: CharSequence?,
        candidates: List<String>,
    ): Boolean = candidates.any { candidate ->
        contains(text, candidate) || contains(contentDescription, candidate)
    }

    /**
     * Like [matchesLabel], but requiring the whole label to be equal to one of the [candidates].
     * Needed whenever one candidate is a prefix of another one shown on the same screen.
     */
    fun matchesExactLabel(
        text: CharSequence?,
        contentDescription: CharSequence?,
        candidates: List<String>,
    ): Boolean = candidates.any { candidate ->
        equalsTrimmed(text, candidate) || equalsTrimmed(contentDescription, candidate)
    }

    private fun contains(haystack: CharSequence?, needle: String): Boolean =
        haystack != null && haystack.toString().contains(needle, ignoreCase = true)

    private fun equalsTrimmed(haystack: CharSequence?, needle: String): Boolean =
        haystack != null && haystack.toString().trim().equals(needle, ignoreCase = true)
}
