/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.playback

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.media.MediaConstants as CarMediaConstants
import androidx.car.app.media.MediaPlaybackManager
import androidx.car.app.media.model.MediaPlaybackTemplate
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CondensedItem
import androidx.car.app.model.CondensedSection
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridSection
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.RowSection
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaConstants
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import `in`.melo.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * Android Auto Templated Media App backed by [MeloPlaybackService] and [AutoLibrary].
 * Renders Spotify-style tabs, 2-column compact bar cards at the top (CondensedSection),
 * large square cover grids below (GridSection), integrated search, and the native Android Auto
 * floating mini-player + full playback template.
 */
@OptIn(ExperimentalCarApi::class, UnstableApi::class)
class MeloCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(sessionInfo: SessionInfo): Session = MeloCarSession()
}

@OptIn(ExperimentalCarApi::class, UnstableApi::class)
internal class MeloCarSession : Session() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableBrowser = MutableStateFlow<MediaBrowser?>(null)
    val browser: StateFlow<MediaBrowser?> = mutableBrowser.asStateFlow()
    private var browserFuture: ListenableFuture<MediaBrowser>? = null
    val artCache = CarArtCache(scope)
    private var carMediaSession: MediaSessionCompat? = null
    private var tokenSentToHost = false
    private var artLoadJob: Job? = null
    private var lastArtUri: Uri? = null
    private var lastArtBitmap: Bitmap? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                android.util.Log.i("MeloCarApp", "CarApp API level=${carContext.carAppApiLevel}")
                initCarMediaSession()
                connectBrowser()
            }

            override fun onStart(owner: LifecycleOwner) {
                registerTokenWithHost()
            }

            override fun onResume(owner: LifecycleOwner) {
                registerTokenWithHost()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
                tokenSentToHost = false
                carMediaSession?.apply {
                    isActive = false
                    release()
                }
                carMediaSession = null
                browserFuture?.let(MediaBrowser::releaseFuture)
                browserFuture = null
                mutableBrowser.value = null
            }
        })
    }

    private fun initCarMediaSession() {
        val session = MediaSessionCompat(carContext, "melo-car-media-session").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { mutableBrowser.value?.play() }
                override fun onPause() { mutableBrowser.value?.pause() }
                override fun onSkipToNext() { mutableBrowser.value?.seekToNext() }
                override fun onSkipToPrevious() { mutableBrowser.value?.seekToPrevious() }
                override fun onSeekTo(pos: Long) { mutableBrowser.value?.seekTo(pos) }
                override fun onCustomAction(action: String?, extras: Bundle?) {
                    val cmd = action ?: return
                    mutableBrowser.value?.sendCustomCommand(SessionCommand(cmd, Bundle.EMPTY), Bundle.EMPTY)
                }
            })
            isActive = true
        }
        carMediaSession = session
        // Host is not bound yet in ON_CREATE; token is registered once ON_START / onGetTemplate fires.
    }

    fun registerTokenWithHost(force: Boolean = false) {
        val session = carMediaSession ?: return
        if (tokenSentToHost && !force) return
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        runCatching {
            carContext.getCarService(MediaPlaybackManager::class.java).registerMediaPlaybackToken(session.sessionToken)
            tokenSentToHost = true
            android.util.Log.i("MeloCarApp", "Registered Car MediaSessionCompat token with host: ${session.sessionToken}")
        }.onFailure { android.util.Log.w("MeloCarApp", "registerMediaPlaybackToken failed", it) }
    }

    private fun syncCarMediaSession(player: MediaBrowser) {
        val session = carMediaSession ?: return
        val item = player.currentMediaItem
        val meta = item?.mediaMetadata
        val title = meta?.title?.toString().orEmpty()
        val artist = meta?.artist?.toString() ?: meta?.subtitle?.toString().orEmpty()
        val album = meta?.albumTitle?.toString().orEmpty()
        val duration = player.duration.takeIf { it > 0 } ?: 0L
        val artUri = meta?.artworkUri

        if (title.isNotBlank() || artist.isNotBlank()) {
            val mdBuilder = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, item?.mediaId ?: "")
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, album)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)
            if (artUri != null) {
                mdBuilder.putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, artUri.toString())
                if (artUri == lastArtUri && lastArtBitmap != null) {
                    mdBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, lastArtBitmap)
                } else {
                    loadArtForSession(artUri, player)
                }
            }
            session.setMetadata(mdBuilder.build())
        }

        val stateCode = when {
            player.playbackState == Player.STATE_BUFFERING -> PlaybackStateCompat.STATE_BUFFERING
            player.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            player.playbackState == Player.STATE_READY || item != null -> PlaybackStateCompat.STATE_PAUSED
            else -> PlaybackStateCompat.STATE_NONE
        }
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO

        val pbBuilder = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(stateCode, player.currentPosition.coerceAtLeast(0L), if (player.isPlaying) 1f else 0f)
            .addCustomAction(
                AutoLibrary.COMMAND_SHUFFLE,
                carContext.getString(R.string.car_shuffle_off),
                R.drawable.ic_car_shuffle,
            )
            .addCustomAction(
                AutoLibrary.COMMAND_LIKE,
                carContext.getString(R.string.car_like),
                R.drawable.ic_car_like,
            )
        session.setPlaybackState(pbBuilder.build())
    }

    private fun loadArtForSession(uri: Uri, player: MediaBrowser) {
        artLoadJob?.cancel()
        artLoadJob = scope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeBitmap(carContext, uri, 320) }
            if (bmp != null) {
                lastArtUri = uri
                lastArtBitmap = bmp
                syncCarMediaSession(player)
            }
        }
    }

    private fun connectBrowser() {
        val token = SessionToken(carContext, ComponentName(carContext, MeloPlaybackService::class.java))
        val future = MediaBrowser.Builder(carContext, token).buildAsync()
        browserFuture = future
        future.addListener({
            runCatching {
                val connected = future.get()
                mutableBrowser.value = connected
                syncCarMediaSession(connected)
                connected.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (events.containsAny(
                                Player.EVENT_MEDIA_ITEM_TRANSITION,
                                Player.EVENT_MEDIA_METADATA_CHANGED,
                                Player.EVENT_IS_PLAYING_CHANGED,
                                Player.EVENT_PLAYBACK_STATE_CHANGED,
                                Player.EVENT_POSITION_DISCONTINUITY,
                                Player.EVENT_TIMELINE_CHANGED,
                            )
                        ) {
                            syncCarMediaSession(connected)
                        }
                    }
                })
            }.onFailure { android.util.Log.w("MeloCarApp", "connectBrowser failed", it) }
        }, carContext.mainExecutor)
    }

    fun registerPlaybackToken() {
        registerTokenWithHost()
        mutableBrowser.value?.let(::syncCarMediaSession)
    }

    fun openNowPlaying() {
        registerPlaybackToken()
        val manager = carContext.getCarService(ScreenManager::class.java)
        if (manager.top !is MeloCarPlaybackScreen) {
            manager.push(MeloCarPlaybackScreen(carContext))
        }
    }

    fun playItem(item: MediaItem, openNowPlaying: Boolean = true) {
        val current = mutableBrowser.value ?: return
        registerPlaybackToken()
        current.setMediaItems(listOf(item))
        current.prepare()
        current.play()
        if (openNowPlaying) {
            openNowPlaying()
        }
    }

    override fun onCreateScreen(intent: Intent): Screen {
        val home = MeloCarHomeScreen(carContext, this)
        if (intent.action == CarMediaConstants.ACTION_SHOW_MEDIA_PLAYBACK) {
            carContext.getCarService(ScreenManager::class.java).push(home)
            return MeloCarPlaybackScreen(carContext)
        }
        return home
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == CarMediaConstants.ACTION_SHOW_MEDIA_PLAYBACK) {
            openNowPlaying()
        }
    }
}

@OptIn(ExperimentalCarApi::class, UnstableApi::class)
internal class MeloCarHomeScreen(
    carContext: CarContext,
    private val session: MeloCarSession,
) : Screen(carContext) {
    private var activeTab = TAB_HOME
    private var loading = true
    private var homeItems: List<MediaItem> = emptyList()
    private var recentItems: List<MediaItem> = emptyList()
    private var playlistItems: List<MediaItem> = emptyList()
    private var libraryItems: List<MediaItem> = emptyList()
    private var invalidateJob: Job? = null
    private val likedBadgeIcon by lazy { gradientTileIcon(carContext, 0xFF1DB954.toInt(), 0xFFFF6A00.toInt(), R.drawable.ic_car_liked) }

    init {
        session.scope.launch {
            session.browser.collect { browser ->
                if (browser != null) loadAll(browser)
            }
        }
    }

    private fun scheduleInvalidate() {
        if (invalidateJob?.isActive == true) return
        invalidateJob = session.scope.launch {
            delay(180)
            invalidate()
        }
    }

    private suspend fun loadAll(browser: MediaBrowser) {
        loading = true
        invalidate()
        val home = fetchChildren(browser, AutoLibrary.HOME)
        val recents = fetchChildren(browser, AutoLibrary.RECENTS)
        val playlists = fetchChildren(browser, AutoLibrary.PLAYLISTS)
        val library = fetchChildren(browser, AutoLibrary.LIBRARY)
        homeItems = home
        recentItems = recents
        playlistItems = playlists
        libraryItems = library
        loading = false
        session.registerPlaybackToken()
        invalidate()
    }

    override fun onGetTemplate(): Template {
        session.registerTokenWithHost()
        val tabTemplate = TabTemplate.Builder(object : TabTemplate.TabCallback {
            override fun onTabSelected(tabContentId: String) {
                if (activeTab != tabContentId) {
                    activeTab = tabContentId
                    invalidate()
                }
            }
        })
            .setHeaderAction(Action.APP_ICON)
            .addTab(tab(TAB_HOME, R.string.nav_bar_home, R.drawable.ic_car_home))
            .addTab(tab(TAB_RECENTS, R.string.home_recent, R.drawable.ic_car_recent))
            .addTab(tab(TAB_PLAYLISTS, R.string.library_tab_playlists, R.drawable.ic_car_playlists))
            .addTab(tab(TAB_LIBRARY, R.string.nav_bar_library, R.drawable.ic_car_library))
            .setActiveTabContentId(activeTab)

        if (loading) {
            return tabTemplate.setLoading(true).build()
        }

        val contentTemplate = when (activeTab) {
            TAB_HOME -> buildHomeTemplate()
            TAB_RECENTS -> buildRecentsTemplate()
            TAB_PLAYLISTS -> buildPlaylistsTemplate()
            else -> buildLibraryTemplate()
        }
        return tabTemplate
            .setTabContents(TabContents.Builder(contentTemplate).build())
            .build()
    }

    private fun tab(id: String, titleRes: Int, @DrawableRes iconRes: Int): Tab =
        Tab.Builder()
            .setContentId(id)
            .setTitle(carContext.getString(titleRes))
            .setIcon(resourceCarIcon(carContext, iconRes))
            .build()

    private fun searchAction(): Action =
        Action.Builder()
            .setIcon(resourceCarIcon(carContext, R.drawable.ic_car_search))
            .setBackgroundColor(CarColor.createCustom(0xFF3A3A3C.toInt(), 0xFF3A3A3C.toInt()))
            .setOnClickListener { screenManager.push(MeloCarSearchScreen(carContext, session)) }
            .build()

    private fun buildHomeTemplate(): Template {
        val builder = SectionedItemTemplate.Builder()
            .addAction(searchAction())

        val browsablePlaylists = playlistItems.filter { it.mediaMetadata.isBrowsable == true }
        val spotifyPlaylists = browsablePlaylists.filter { it.mediaId.startsWith("${AutoLibrary.COLLECTION_PREFIX}spotify:") }
        val otherPlaylists = browsablePlaylists.filterNot { it.mediaId.startsWith("${AutoLibrary.COLLECTION_PREFIX}spotify:") }
        val quickPlaylists = (spotifyPlaylists + otherPlaylists).take(5)

        // Top section: Spotify-style 2-column horizontal bar cards (Liked Songs + top 5 playlists).
        if (carContext.carAppApiLevel >= 9) {
            val quickBars = CondensedSection.Builder()
                .setIncompleteLastRowStrategy(CondensedSection.INCOMPLETE_LAST_ROW_AS_IS)
            quickBars.addItem(
                CondensedItem.Builder()
                    .setTitle(carContext.getString(R.string.liked_title))
                    .setLeadingImage(likedBadgeIcon, CondensedItem.IMAGE_TYPE_LARGE)
                    .setOnClickListener {
                        screenManager.push(
                            MeloCarCollectionScreen(
                                carContext,
                                session,
                                AutoLibrary.LIKED,
                                carContext.getString(R.string.liked_title),
                                asGrid = false,
                            ),
                        )
                    }
                    .build(),
            )
            quickPlaylists.forEach { item ->
                quickBars.addItem(condensedBarFor(item, fallbackIcon = R.drawable.ic_car_playlists))
            }
            builder.addSection(quickBars.build())
        } else {
            val quickGrid = GridSection.Builder()
                .setItemSize(GridSection.ITEM_SIZE_SMALL)
            quickGrid.addItem(
                GridItem.Builder()
                    .setTitle(carContext.getString(R.string.liked_title))
                    .setImage(likedBadgeIcon, GridItem.IMAGE_TYPE_LARGE)
                    .setOnClickListener {
                        screenManager.push(
                            MeloCarCollectionScreen(
                                carContext,
                                session,
                                AutoLibrary.LIKED,
                                carContext.getString(R.string.liked_title),
                                asGrid = false,
                            ),
                        )
                    }
                    .build(),
            )
            quickPlaylists.forEach { item ->
                quickGrid.addItem(gridItemFor(item, fallbackIcon = R.drawable.ic_car_playlists))
            }
            builder.addSection(quickGrid.build())
        }

        // Below: suggested shelves with large square artwork and short text underneath.
        val recentGroupTitle = carContext.getString(R.string.home_recent)
        val grouped = LinkedHashMap<String, MutableList<MediaItem>>()
        homeItems.forEach { item ->
            val group = item.mediaMetadata.extras?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE)
                ?.takeIf { it.isNotBlank() } ?: return@forEach
            if (group == recentGroupTitle) return@forEach
            grouped.getOrPut(group) { mutableListOf() }.add(item)
        }
        if (grouped.isNotEmpty()) {
            grouped.entries.take(4).forEach { (title, items) ->
                val section = GridSection.Builder()
                    .setTitle(title)
                    .setItemSize(GridSection.ITEM_SIZE_LARGE)
                    .apply {
                        if (carContext.carAppApiLevel >= 9) {
                            setIncompleteLastRowStrategy(GridSection.INCOMPLETE_LAST_ROW_TRUNCATE)
                        }
                    }
                items.take(8).forEach { item ->
                    section.addItem(gridItemFor(item, fallbackIcon = R.drawable.ic_car_playlists))
                }
                builder.addSection(section.build())
            }
        } else {
            val remainingPlaylists = browsablePlaylists.drop(5)
            if (remainingPlaylists.isNotEmpty()) {
                val morePlaylists = GridSection.Builder()
                    .setTitle(carContext.getString(R.string.library_tab_playlists))
                    .setItemSize(GridSection.ITEM_SIZE_LARGE)
                remainingPlaylists.take(8).forEach { item ->
                    morePlaylists.addItem(gridItemFor(item, fallbackIcon = R.drawable.ic_car_playlists))
                }
                builder.addSection(morePlaylists.build())
            }
            if (recentItems.isNotEmpty()) {
                val recentGrid = GridSection.Builder()
                    .setTitle(recentGroupTitle)
                    .setItemSize(GridSection.ITEM_SIZE_LARGE)
                recentItems.take(8).forEach { item ->
                    recentGrid.addItem(gridItemFor(item, fallbackIcon = R.drawable.ic_car_recent))
                }
                builder.addSection(recentGrid.build())
            }
        }

        return builder.build()
    }

    private fun buildRecentsTemplate(): Template {
        val builder = SectionedItemTemplate.Builder()
            .addAction(searchAction())
        val section = RowSection.Builder()
            .setTitle(carContext.getString(R.string.home_recent))
        if (recentItems.isEmpty()) {
            section.setNoItemsMessage(carContext.getString(R.string.auto_empty_list))
        } else {
            recentItems.take(30).forEach { item ->
                section.addItem(rowFor(item, fallbackIcon = R.drawable.ic_car_recent))
            }
        }
        builder.addSection(section.build())
        return builder.build()
    }

    private fun buildPlaylistsTemplate(): Template {
        val builder = SectionedItemTemplate.Builder()
            .addAction(searchAction())
        val section = GridSection.Builder()
            .setTitle(carContext.getString(R.string.library_tab_playlists))
            .setItemSize(GridSection.ITEM_SIZE_LARGE)
        val playableOrBrowsable = playlistItems.filter { it.mediaMetadata.isBrowsable == true || it.mediaMetadata.isPlayable == true }
        if (playableOrBrowsable.isEmpty()) {
            section.setNoItemsMessage(carContext.getString(R.string.auto_empty_playlists))
        } else {
            playableOrBrowsable.take(30).forEach { item ->
                section.addItem(gridItemFor(item, fallbackIcon = R.drawable.ic_car_playlists))
            }
        }
        builder.addSection(section.build())
        return builder.build()
    }

    private fun buildLibraryTemplate(): Template {
        val builder = SectionedItemTemplate.Builder()
            .addAction(searchAction())
        val section = RowSection.Builder()
            .setTitle(carContext.getString(R.string.nav_bar_library))
        val folders = libraryItems.ifEmpty {
            listOf(
                folderStub(AutoLibrary.LIKED, R.string.liked_title),
                folderStub(AutoLibrary.DOWNLOADS, R.string.library_tab_downloads),
                folderStub(AutoLibrary.ALBUMS, R.string.library_tab_albums),
                folderStub(AutoLibrary.ARTISTS, R.string.library_tab_artists),
            )
        }
        folders.forEach { item ->
            val iconRes = when (item.mediaId) {
                AutoLibrary.LIKED -> R.drawable.ic_car_liked
                AutoLibrary.DOWNLOADS -> R.drawable.ic_car_downloads
                AutoLibrary.ALBUMS -> R.drawable.ic_car_albums
                AutoLibrary.ARTISTS -> R.drawable.ic_car_artists
                AutoLibrary.QUEUE -> R.drawable.ic_car_queue
                AutoLibrary.PODCASTS -> R.drawable.ic_car_podcasts
                AutoLibrary.AUDIOBOOKS -> R.drawable.ic_car_audiobooks
                AutoLibrary.RECENTS -> R.drawable.ic_car_recent
                AutoLibrary.PLAYLISTS -> R.drawable.ic_car_playlists
                else -> R.drawable.ic_car_library
            }
            val gridFolder = item.mediaId == AutoLibrary.ALBUMS || item.mediaId == AutoLibrary.ARTISTS || item.mediaId == AutoLibrary.PLAYLISTS
            val title = item.mediaMetadata.title?.toString().orEmpty().ifBlank { carContext.getString(R.string.nav_bar_library) }
            section.addItem(
                Row.Builder()
                    .setTitle(title)
                    .setImage(resourceCarIcon(carContext, iconRes), Row.IMAGE_TYPE_ICON)
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(MeloCarCollectionScreen(carContext, session, item.mediaId, title, asGrid = gridFolder))
                    }
                    .build(),
            )
        }
        builder.addSection(section.build())
        return builder.build()
    }

    private fun folderStub(id: String, titleRes: Int): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(carContext.getString(titleRes))
                    .setIsBrowsable(true)
                    .build(),
            )
            .build()

    private fun condensedBarFor(item: MediaItem, @DrawableRes fallbackIcon: Int): CondensedItem {
        val title = item.mediaMetadata.title?.toString().orEmpty().ifBlank { " " }
        val art = session.artCache.getOrLoad(carContext, item.mediaMetadata.artworkUri, ::scheduleInvalidate)
        return CondensedItem.Builder()
            .setTitle(title)
            .setLeadingImage(
                art ?: resourceCarIcon(carContext, fallbackIcon),
                if (art != null) CondensedItem.IMAGE_TYPE_LARGE else CondensedItem.IMAGE_TYPE_SMALL,
            )
            .setOnClickListener { onItemClick(item) }
            .build()
    }

    private fun gridItemFor(item: MediaItem, @DrawableRes fallbackIcon: Int): GridItem {
        val title = item.mediaMetadata.title?.toString().orEmpty().ifBlank { " " }
        val subtitle = item.mediaMetadata.subtitle?.toString()
            ?: item.mediaMetadata.artist?.toString()
        val art = session.artCache.getOrLoad(carContext, item.mediaMetadata.artworkUri, ::scheduleInvalidate)
        val builder = GridItem.Builder().setTitle(title)
        if (!subtitle.isNullOrBlank()) builder.setText(subtitle)
        if (art != null) builder.setImage(art, GridItem.IMAGE_TYPE_LARGE)
        else builder.setImage(resourceCarIcon(carContext, fallbackIcon), GridItem.IMAGE_TYPE_ICON)
        builder.setOnClickListener { onItemClick(item) }
        return builder.build()
    }

    private fun rowFor(item: MediaItem, @DrawableRes fallbackIcon: Int): Row {
        val title = item.mediaMetadata.title?.toString().orEmpty().ifBlank { " " }
        val subtitle = item.mediaMetadata.artist?.toString()
            ?: item.mediaMetadata.subtitle?.toString()
        val art = session.artCache.getOrLoad(carContext, item.mediaMetadata.artworkUri, ::scheduleInvalidate)
        val builder = Row.Builder().setTitle(title)
        if (!subtitle.isNullOrBlank()) builder.addText(subtitle)
        if (art != null) builder.setImage(art, Row.IMAGE_TYPE_LARGE)
        else builder.setImage(resourceCarIcon(carContext, fallbackIcon), Row.IMAGE_TYPE_ICON)
        val browsable = item.mediaMetadata.isBrowsable == true && item.mediaMetadata.isPlayable != true
        if (browsable) builder.setBrowsable(true)
        builder.setOnClickListener { onItemClick(item) }
        return builder.build()
    }

    private fun onItemClick(item: MediaItem) {
        if (item.mediaMetadata.isBrowsable == true && item.mediaMetadata.isPlayable != true) {
            val title = item.mediaMetadata.title?.toString().orEmpty()
            screenManager.push(MeloCarCollectionScreen(carContext, session, item.mediaId, title, asGrid = false))
        } else if (item.mediaMetadata.isPlayable == true) {
            session.playItem(item)
        }
    }

    companion object {
        private const val TAB_HOME = "car_tab_home"
        private const val TAB_RECENTS = "car_tab_recents"
        private const val TAB_PLAYLISTS = "car_tab_playlists"
        private const val TAB_LIBRARY = "car_tab_library"
    }
}

@OptIn(ExperimentalCarApi::class, UnstableApi::class)
internal class MeloCarCollectionScreen(
    carContext: CarContext,
    private val session: MeloCarSession,
    private val parentId: String,
    private val title: String,
    private val asGrid: Boolean,
) : Screen(carContext) {
    private var loading = true
    private var items: List<MediaItem> = emptyList()
    private var invalidateJob: Job? = null

    init {
        session.scope.launch {
            val browser = session.browser.value
            if (browser != null) {
                items = fetchChildren(browser, parentId)
            }
            loading = false
            invalidate()
        }
    }

    private fun scheduleInvalidate() {
        if (invalidateJob?.isActive == true) return
        invalidateJob = session.scope.launch {
            delay(180)
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val header = Header.Builder()
            .setTitle(title.ifBlank { carContext.getString(R.string.app_name) })
            .setStartHeaderAction(Action.BACK)
            .build()
        val builder = SectionedItemTemplate.Builder()
            .setHeader(header)

        if (loading) {
            return builder.setLoading(true).build()
        }

        val interactive = items.filter { it.mediaMetadata.isBrowsable == true || it.mediaMetadata.isPlayable == true }
        if (asGrid) {
            val grid = GridSection.Builder().setItemSize(GridSection.ITEM_SIZE_LARGE)
            if (interactive.isEmpty()) {
                grid.setNoItemsMessage(carContext.getString(R.string.auto_empty_list))
            } else {
                interactive.take(40).forEach { item ->
                    val art = session.artCache.getOrLoad(carContext, item.mediaMetadata.artworkUri, ::scheduleInvalidate)
                    val g = GridItem.Builder().setTitle(item.mediaMetadata.title?.toString().orEmpty().ifBlank { " " })
                    val sub = item.mediaMetadata.subtitle?.toString() ?: item.mediaMetadata.artist?.toString()
                    if (!sub.isNullOrBlank()) g.setText(sub)
                    if (art != null) g.setImage(art, GridItem.IMAGE_TYPE_LARGE)
                    else g.setImage(resourceCarIcon(carContext, R.drawable.ic_car_playlists), GridItem.IMAGE_TYPE_ICON)
                    g.setOnClickListener { openOrPlay(item) }
                    grid.addItem(g.build())
                }
            }
            builder.addSection(grid.build())
        } else {
            val rows = RowSection.Builder()
            if (interactive.isEmpty()) {
                rows.setNoItemsMessage(carContext.getString(R.string.auto_empty_list))
            } else {
                interactive.take(50).forEach { item ->
                    val isShuffle = item.mediaId.startsWith(AutoLibrary.SHUFFLE_PLAY_PREFIX)
                    val art = if (isShuffle) null else session.artCache.getOrLoad(carContext, item.mediaMetadata.artworkUri, ::scheduleInvalidate)
                    val row = Row.Builder().setTitle(item.mediaMetadata.title?.toString().orEmpty().ifBlank { " " })
                    val sub = item.mediaMetadata.artist?.toString() ?: item.mediaMetadata.subtitle?.toString()
                    if (!sub.isNullOrBlank()) row.addText(sub)
                    if (isShuffle) row.setImage(resourceCarIcon(carContext, R.drawable.ic_car_shuffle), Row.IMAGE_TYPE_ICON)
                    else if (art != null) row.setImage(art, Row.IMAGE_TYPE_LARGE)
                    else row.setImage(resourceCarIcon(carContext, R.drawable.ic_car_playlists), Row.IMAGE_TYPE_ICON)
                    val browsable = item.mediaMetadata.isBrowsable == true && item.mediaMetadata.isPlayable != true
                    if (browsable) row.setBrowsable(true)
                    row.setOnClickListener { openOrPlay(item) }
                    rows.addItem(row.build())
                }
            }
            builder.addSection(rows.build())
        }
        return builder.build()
    }

    private fun openOrPlay(item: MediaItem) {
        if (item.mediaMetadata.isBrowsable == true && item.mediaMetadata.isPlayable != true) {
            screenManager.push(
                MeloCarCollectionScreen(
                    carContext,
                    session,
                    item.mediaId,
                    item.mediaMetadata.title?.toString().orEmpty(),
                    asGrid = false,
                ),
            )
        } else if (item.mediaMetadata.isPlayable == true) {
            session.playItem(item)
        }
    }
}

@OptIn(ExperimentalCarApi::class)
internal class MeloCarPlaybackScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template =
        MediaPlaybackTemplate.Builder()
            .setHeader(
                Header.Builder()
                    .setStartHeaderAction(Action.BACK)
                    .build(),
            )
            .build()
}

@OptIn(ExperimentalCarApi::class, UnstableApi::class)
internal class MeloCarSearchScreen(
    carContext: CarContext,
    private val session: MeloCarSession,
) : Screen(carContext) {
    private var query = ""
    private var searching = false
    private var results: List<MediaItem> = emptyList()
    private var searchJob: Job? = null
    private var invalidateJob: Job? = null

    private fun scheduleInvalidate() {
        if (invalidateJob?.isActive == true) return
        invalidateJob = session.scope.launch {
            delay(180)
            invalidate()
        }
    }

    private fun runSearch(text: String) {
        query = text.trim()
        searchJob?.cancel()
        if (query.length < 2) {
            results = emptyList()
            searching = false
            invalidate()
            return
        }
        val browser = session.browser.value ?: return
        searching = true
        invalidate()
        searchJob = session.scope.launch {
            delay(300)
            runCatching {
                browser.search(query, null).awaitResult()
                val found = browser.getSearchResult(query, 0, 20, null).awaitResult()
                results = found?.value?.toList().orEmpty()
            }
            searching = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        if (results.isEmpty() && query.length >= 2 && !searching) {
            list.setNoItemsMessage(carContext.getString(R.string.auto_empty_list))
        } else {
            results.take(12).forEach { item ->
                val art = session.artCache.getOrLoad(carContext, item.mediaMetadata.artworkUri, ::scheduleInvalidate)
                val row = Row.Builder().setTitle(item.mediaMetadata.title?.toString().orEmpty().ifBlank { " " })
                val sub = item.mediaMetadata.artist?.toString() ?: item.mediaMetadata.subtitle?.toString()
                if (!sub.isNullOrBlank()) row.addText(sub)
                if (art != null) row.setImage(art, Row.IMAGE_TYPE_LARGE)
                else row.setImage(resourceCarIcon(carContext, R.drawable.ic_car_playlists), Row.IMAGE_TYPE_ICON)
                val browsable = item.mediaMetadata.isBrowsable == true && item.mediaMetadata.isPlayable != true
                if (browsable) row.setBrowsable(true)
                row.setOnClickListener {
                    if (browsable) {
                        screenManager.push(
                            MeloCarCollectionScreen(
                                carContext,
                                session,
                                item.mediaId,
                                item.mediaMetadata.title?.toString().orEmpty(),
                                asGrid = false,
                            ),
                        )
                    } else if (item.mediaMetadata.isPlayable == true) {
                        session.playItem(item)
                    }
                }
                list.addItem(row.build())
            }
        }
        return SearchTemplate.Builder(object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) = runSearch(searchText)
            override fun onSearchSubmitted(searchTerm: String) = runSearch(searchTerm)
        })
            .setHeaderAction(Action.BACK)
            .setShowKeyboardByDefault(true)
            .setInitialSearchText(query)
            .setLoading(searching)
            .apply { if (!searching) setItemList(list.build()) }
            .build()
    }
}

internal class CarArtCache(private val scope: CoroutineScope) {
    private val cache = LruCache<String, CarIcon>(64)
    private val loading = ConcurrentHashMap.newKeySet<String>()

    fun getOrLoad(context: Context, uri: Uri?, onLoaded: () -> Unit): CarIcon? {
        if (uri == null) return null
        val key = uri.toString()
        cache.get(key)?.let { return it }
        if (!loading.add(key)) return null
        scope.launch {
            val icon = withContext(Dispatchers.IO) { decodeCarIcon(context, uri) }
            loading.remove(key)
            if (icon != null) {
                cache.put(key, icon)
                onLoaded()
            }
        }
        return null
    }

    private fun decodeCarIcon(context: Context, uri: Uri): CarIcon? =
        decodeBitmap(context, uri, 192)?.let { CarIcon.Builder(IconCompat.createWithBitmap(it)).build() }
}

private fun decodeBitmap(context: Context, uri: Uri, maxSize: Int): Bitmap? = runCatching {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (maxDim / sample > maxSize * 2) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    if (decoded.width > maxSize || decoded.height > maxSize) {
        Bitmap.createScaledBitmap(decoded, maxSize, maxSize, true).also { if (it !== decoded) decoded.recycle() }
    } else decoded
}.getOrNull()

private fun resourceCarIcon(context: Context, @DrawableRes resId: Int): CarIcon =
    CarIcon.Builder(IconCompat.createWithResource(context, resId)).build()

/** Renders a square gradient tile with a centered white icon (e.g. Liked Songs card). */
private fun gradientTileIcon(context: Context, startColor: Int, endColor: Int, @DrawableRes iconRes: Int): CarIcon {
    val size = 192
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), startColor, endColor, Shader.TileMode.CLAMP)
    }
    canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
    ContextCompat.getDrawable(context, iconRes)?.mutate()?.let { drawable ->
        drawable.setTint(0xFFFFFFFF.toInt())
        val pad = size / 4
        drawable.setBounds(pad, pad, size - pad, size - pad)
        drawable.draw(canvas)
    }
    return CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()
}

private suspend fun fetchChildren(browser: MediaBrowser, parentId: String): List<MediaItem> =
    runCatching { browser.getChildren(parentId, 0, 50, null).awaitResult()?.value?.toList().orEmpty() }
        .getOrDefault(emptyList())

private suspend fun <T> ListenableFuture<T>.awaitResult(): T? = suspendCancellableCoroutine { cont ->
    addListener({
        if (cont.isActive) cont.resume(runCatching { get() }.getOrNull())
    }, { it.run() })
    cont.invokeOnCancellation { cancel(false) }
}
