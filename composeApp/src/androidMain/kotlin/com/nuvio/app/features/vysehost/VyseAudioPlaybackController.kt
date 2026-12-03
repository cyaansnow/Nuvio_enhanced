package com.nuvio.app.features.vysehost

import com.nuvio.app.features.audio.AudioKind
import com.nuvio.app.features.audio.AudioPlaybackEngine
import com.nuvio.app.features.audio.AudioTrackInfo
import com.nuvio.plus.core.player.AudioDomain
import com.nuvio.plus.core.player.AudioPlaybackController
import com.nuvio.plus.core.player.AudioPlaybackState
import com.nuvio.plus.core.player.AudioRepeatMode
import com.nuvio.plus.core.player.AudioTrackItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.URI

internal object VyseAudioPlaybackController : AudioPlaybackController {
    internal const val AUDIOBOOK_PARENT_ID = "vyse_audiobook"
    private const val LOOKAHEAD_DELAY_MS = 15_000L
    private const val URL_EXPIRY_BUFFER_MS = 60_000L
    private const val MAX_FAIL_STREAK = 3
    private const val FAIL_BACKOFF_STEP_MS = 800L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private var originalQueue: List<AudioTrackItem> = emptyList()
    private var lazyTrackResolver: (suspend (AudioTrackItem) -> AudioTrackItem?)? = null
    private var autoplayExtensionProvider: (suspend (AudioTrackItem, Set<String>) -> List<AudioTrackItem>)? = null
    private var cacheInvalidator: ((String?) -> Unit)? = null
    private var onTrackStartedListener: ((AudioTrackItem) -> Unit)? = null
    private var onAudiobookProgressListener: ((bookId: String, chapterIndex: Int, positionMs: Long) -> Unit)? = null

    private var resolveJob: Job? = null
    private var recoveryJob: Job? = null
    private var lookAheadJob: Job? = null
    private var autoplayJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var activeEngineTrackId: String? = null
    private var activeDomain: AudioDomain? = null
    private var lastSavedAudiobookBucket: Long = -1L

    private var troubleRetriesForTrack = 0
    private var currentTrackStarted = false
    private var isStale = false
    private var userPaused = false
    private var failStreak = 0

    init {
        AudioPlaybackEngine.setOnEndedListener {
            handleTrackEnded()
        }
        AudioPlaybackEngine.setOnErrorListener { track, _ ->
            handleEngineTrouble(track.id, _state.value.positionMs)
        }
        AudioPlaybackEngine.setOnPrematureEndListener { track, posMs, _ ->
            handleEngineTrouble(track.id, posMs)
        }
        AudioPlaybackEngine.setOnNetworkChangedListener {
            cacheInvalidator?.invoke(null)
            if (userPaused && _state.value.currentTrack != null) {
                isStale = true
            }
        }
        AudioPlaybackEngine.setPlayHandler {
            resumeWithFreshCheck()
        }
        AudioPlaybackEngine.setSkipHandlers(
            onNext = { skipNext() },
            onPrevious = { skipPrevious() },
        )
        scope.launch {
            AudioPlaybackEngine.state.collect { engineState ->
                val activeId = activeEngineTrackId ?: return@collect
                val engineTrack = engineState.currentTrack
                if (engineTrack == null || engineTrack.id != activeId) {
                    if (engineTrack == null && _state.value.currentTrack != null) {
                        // Engine stopped externally (e.g. notification Stop/dismiss)
                        activeEngineTrackId = null
                        sleepTimerJob?.cancel()
                        resolveJob?.cancel()
                        recoveryJob?.cancel()
                        lookAheadJob?.cancel()
                        autoplayJob?.cancel()
                        _state.value = AudioPlaybackState()
                    }
                    return@collect
                }
                if (engineState.isPlaying && engineState.positionMs > 1_000L) {
                    currentTrackStarted = true
                    failStreak = 0
                }
                val wasPlaying = _state.value.isPlaying
                _state.update { s ->
                    s.copy(
                        isPlaying = engineState.isPlaying,
                        positionMs = engineState.positionMs,
                        durationMs = engineState.durationMs.takeIf { it > 0L } ?: s.durationMs,
                    )
                }
                if (engineTrack.kind == AudioKind.AUDIOBOOK) {
                    val bucket = engineState.positionMs / 5_000L
                    if ((wasPlaying && !engineState.isPlaying) || (engineState.isPlaying && bucket != lastSavedAudiobookBucket)) {
                        lastSavedAudiobookBucket = bucket
                        emitAudiobookProgress()
                    }
                }
            }
        }
    }

    internal fun setCacheInvalidator(invalidator: ((String?) -> Unit)?) {
        cacheInvalidator = invalidator
    }

    internal fun setOnTrackStartedListener(listener: ((AudioTrackItem) -> Unit)?) {
        onTrackStartedListener = listener
    }

    internal fun setOnAudiobookProgressListener(listener: ((bookId: String, chapterIndex: Int, positionMs: Long) -> Unit)?) {
        onAudiobookProgressListener = listener
    }

    private fun emitAudiobookProgress() {
        val s = _state.value
        val track = s.currentTrack ?: return
        if (track.domain != AudioDomain.AUDIOBOOK) return
        val bookId = track.id.substringBefore("#chapter_")
        if (bookId.isNotBlank()) {
            onAudiobookProgressListener?.invoke(bookId, s.currentIndex.coerceAtLeast(0), s.positionMs.coerceAtLeast(0L))
        }
    }

    override fun playQueue(tracks: List<AudioTrackItem>, startIndex: Int, startPositionMs: Long) {
        if (tracks.isEmpty()) return
        val idx = startIndex.coerceIn(0, tracks.lastIndex)
        val nextDomain = tracks[idx].domain
        val domainChanged = activeDomain != null && activeDomain != nextDomain
        activeDomain = nextDomain
        lastSavedAudiobookBucket = -1L
        originalQueue = tracks
        failStreak = 0
        userPaused = false
        if (domainChanged) {
            sleepTimerJob?.cancel()
            sleepTimerJob = null
            if (nextDomain == AudioDomain.MUSIC) {
                AudioPlaybackEngine.setPlaybackSpeed(1.0f)
            }
        }
        _state.update {
            it.copy(
                queue = tracks,
                currentIndex = idx,
                isPlaying = true,
                positionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = 0L,
                playbackSpeed = if (domainChanged && nextDomain == AudioDomain.MUSIC) 1.0f else it.playbackSpeed,
                repeatMode = if (domainChanged) AudioRepeatMode.OFF else it.repeatMode,
                sleepTimerRemainingMs = if (domainChanged) null else it.sleepTimerRemainingMs,
                sleepAtChapterEnd = if (domainChanged) false else it.sleepAtChapterEnd,
                shuffleEnabled = false,
                autoAddedTrackIds = emptySet(),
                errorMessage = null,
            )
        }
        playIndex(idx, startPositionMs.coerceAtLeast(0L))
    }

    override fun playQueueShuffled(tracks: List<AudioTrackItem>) {
        if (tracks.isEmpty()) return
        val shuffled = tracks.shuffled()
        val nextDomain = shuffled[0].domain
        val domainChanged = activeDomain != null && activeDomain != nextDomain
        activeDomain = nextDomain
        lastSavedAudiobookBucket = -1L
        originalQueue = tracks
        failStreak = 0
        userPaused = false
        if (domainChanged) {
            sleepTimerJob?.cancel()
            sleepTimerJob = null
            if (nextDomain == AudioDomain.MUSIC) {
                AudioPlaybackEngine.setPlaybackSpeed(1.0f)
            }
        }
        _state.update {
            it.copy(
                queue = shuffled,
                currentIndex = 0,
                isPlaying = true,
                positionMs = 0L,
                durationMs = 0L,
                playbackSpeed = if (domainChanged && nextDomain == AudioDomain.MUSIC) 1.0f else it.playbackSpeed,
                repeatMode = if (domainChanged) AudioRepeatMode.OFF else it.repeatMode,
                sleepTimerRemainingMs = if (domainChanged) null else it.sleepTimerRemainingMs,
                sleepAtChapterEnd = if (domainChanged) false else it.sleepAtChapterEnd,
                shuffleEnabled = true,
                autoAddedTrackIds = emptySet(),
                errorMessage = null,
            )
        }
        playIndex(0, 0L)
    }

    override fun updateTrackStream(trackId: String, streamUrl: String, headers: Map<String, String>) {
        if (trackId.isBlank() || streamUrl.isBlank()) return
        _state.update { s ->
            val updated = s.queue.map { t ->
                if (t.id == trackId) t.copy(streamUrl = streamUrl, headers = headers) else t
            }
            s.copy(queue = updated)
        }
        originalQueue = originalQueue.map { t ->
            if (t.id == trackId) t.copy(streamUrl = streamUrl, headers = headers) else t
        }
        val cur = _state.value
        val active = cur.currentTrack
        if (active != null && active.id == trackId && !cur.isPlaying && !userPaused && !needsResolution(streamUrl)) {
            activeEngineTrackId = active.id
            val info = active.copy(streamUrl = streamUrl, headers = headers).toAudioTrackInfo()
            AudioPlaybackEngine.setPlaybackSpeed(cur.playbackSpeed)
            AudioPlaybackEngine.play(
                track = info,
                queue = listOf(info),
                startPositionMs = cur.positionMs.coerceAtLeast(0L),
            )
        }
    }

    override fun setLazyTrackResolver(resolver: (suspend (AudioTrackItem) -> AudioTrackItem?)?) {
        lazyTrackResolver = resolver
    }

    override fun setAutoplayExtensionProvider(provider: (suspend (AudioTrackItem, Set<String>) -> List<AudioTrackItem>)?) {
        autoplayExtensionProvider = provider
    }

    override fun addNext(track: AudioTrackItem) {
        var anchorId: String? = null
        _state.update { s ->
            if (s.queue.isEmpty()) return@update s
            anchorId = s.currentTrack?.id
            val insertAt = (s.currentIndex + 1).coerceIn(0, s.queue.size)
            val nextQueue = s.queue.toMutableList().apply { add(insertAt, track) }
            s.copy(queue = nextQueue)
        }
        if (originalQueue.isNotEmpty()) {
            val origIdx = anchorId?.let { id -> originalQueue.indexOfFirst { it.id == id } } ?: -1
            val origInsertAt = if (origIdx >= 0) origIdx + 1 else originalQueue.size
            originalQueue = originalQueue.toMutableList().apply { add(origInsertAt.coerceIn(0, size), track) }
        }
    }

    override fun addToQueue(track: AudioTrackItem) {
        _state.update { s ->
            if (s.queue.isEmpty()) return@update s
            s.copy(queue = s.queue + track)
        }
        if (originalQueue.isNotEmpty()) {
            originalQueue = originalQueue + track
        }
    }

    override fun removeFromQueue(index: Int) {
        var removedId: String? = null
        _state.update { s ->
            if (index !in s.queue.indices || s.queue.size <= 1) return@update s
            removedId = s.queue[index].id
            val nextQueue = s.queue.toMutableList().apply { removeAt(index) }
            val nextIndex = when {
                index < s.currentIndex -> s.currentIndex - 1
                index == s.currentIndex -> s.currentIndex.coerceAtMost(nextQueue.lastIndex)
                else -> s.currentIndex
            }
            s.copy(queue = nextQueue, currentIndex = nextIndex)
        }
        val id = removedId ?: return
        val origIdx = originalQueue.indexOfFirst { it.id == id }
        if (origIdx >= 0 && originalQueue.size > 1) {
            originalQueue = originalQueue.toMutableList().apply { removeAt(origIdx) }
        }
    }

    override fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        _state.update { s ->
            if (fromIndex !in s.queue.indices || toIndex !in s.queue.indices || fromIndex == toIndex) return@update s
            val nextQueue = s.queue.toMutableList()
            val moved = nextQueue.removeAt(fromIndex)
            nextQueue.add(toIndex, moved)
            val currentId = s.currentTrack?.id
            val nextIndex = if (currentId != null) {
                nextQueue.indexOfFirst { it.id == currentId }.takeIf { it >= 0 } ?: s.currentIndex
            } else {
                s.currentIndex
            }
            if (!s.shuffleEnabled) {
                originalQueue = nextQueue
            }
            s.copy(queue = nextQueue, currentIndex = nextIndex)
        }
    }

    override fun toggleShuffle() {
        _state.update { s ->
            val current = s.currentTrack
            if (s.queue.size <= 1 || current == null) {
                return@update s.copy(shuffleEnabled = !s.shuffleEnabled)
            }
            if (!s.shuffleEnabled) {
                if (originalQueue.isEmpty()) originalQueue = s.queue
                val remaining = s.queue.filterIndexed { i, _ -> i != s.currentIndex }.shuffled()
                s.copy(
                    queue = listOf(current) + remaining,
                    currentIndex = 0,
                    shuffleEnabled = true,
                )
            } else {
                val restored = originalQueue.ifEmpty { s.queue }
                val idx = restored.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
                s.copy(
                    queue = restored,
                    currentIndex = idx,
                    shuffleEnabled = false,
                )
            }
        }
    }

    override fun cycleRepeat() {
        _state.update { s ->
            val next = when (s.repeatMode) {
                AudioRepeatMode.OFF -> AudioRepeatMode.ALL
                AudioRepeatMode.ALL -> AudioRepeatMode.ONE
                AudioRepeatMode.ONE -> AudioRepeatMode.OFF
            }
            s.copy(repeatMode = next)
        }
    }

    override fun setAutoplayEnabled(enabled: Boolean) {
        _state.update { it.copy(autoplayEnabled = enabled) }
    }

    override fun extendQueue(tracks: List<AudioTrackItem>, asAutoAdded: Boolean) {
        if (tracks.isEmpty()) return
        var addedTracks: List<AudioTrackItem> = emptyList()
        _state.update { s ->
            val existingIds = s.queue.map { it.id }.toSet()
            val uniqueNew = tracks.filter { it.id !in existingIds }
            if (uniqueNew.isEmpty()) return@update s
            addedTracks = uniqueNew
            val newAutoIds = if (asAutoAdded) s.autoAddedTrackIds + uniqueNew.map { it.id } else s.autoAddedTrackIds
            s.copy(
                queue = s.queue + uniqueNew,
                autoAddedTrackIds = newAutoIds,
            )
        }
        if (addedTracks.isNotEmpty() && originalQueue.isNotEmpty()) {
            val origIds = originalQueue.mapTo(HashSet()) { it.id }
            val uniqueOrig = addedTracks.filter { it.id !in origIds }
            if (uniqueOrig.isNotEmpty()) {
                originalQueue = originalQueue + uniqueOrig
            }
        }
    }

    override fun jumpToQueueIndex(index: Int) {
        val q = _state.value.queue
        if (index !in q.indices) return
        failStreak = 0
        userPaused = false
        _state.update { it.copy(currentIndex = index, positionMs = 0L, durationMs = 0L, errorMessage = null) }
        emitAudiobookProgress()
        playIndex(index, 0L)
    }

    override fun togglePlayPause() {
        if (_state.value.isPlaying) {
            userPaused = true
            AudioPlaybackEngine.pause()
            emitAudiobookProgress()
        } else {
            resumeWithFreshCheck()
        }
    }

    private fun resumeWithFreshCheck() {
        userPaused = false
        val cur = _state.value.currentTrack ?: return
        if (isStale || isUrlExpiringSoon(cur.streamUrl, URL_EXPIRY_BUFFER_MS)) {
            isStale = false
            cacheInvalidator?.invoke(cur.id)
            recoveryJob?.cancel()
            recoveryJob = scope.launch {
                val resolver = lazyTrackResolver
                val resolved = if (resolver != null) {
                    runCatching { resolver(cur.copy(streamUrl = "yt:${cur.id}")) }.getOrNull()
                } else {
                    null
                }
                if (resolved != null && !needsResolution(resolved.streamUrl)) {
                    updateTrackStream(resolved.id, resolved.streamUrl, resolved.headers)
                    activeEngineTrackId = resolved.id
                    val info = resolved.toAudioTrackInfo()
                    AudioPlaybackEngine.setPlaybackSpeed(_state.value.playbackSpeed)
                    AudioPlaybackEngine.play(info, listOf(info), _state.value.positionMs.coerceAtLeast(0L))
                } else {
                    AudioPlaybackEngine.resume()
                }
            }
        } else {
            AudioPlaybackEngine.resume()
        }
    }

    override fun skipNext() {
        val s = _state.value
        val nextIdx = s.currentIndex + 1
        userPaused = false
        if (nextIdx in s.queue.indices) {
            _state.update { it.copy(currentIndex = nextIdx, positionMs = 0L, durationMs = 0L, errorMessage = null) }
            emitAudiobookProgress()
            playIndex(nextIdx, 0L)
        } else if (s.repeatMode == AudioRepeatMode.ALL && s.queue.isNotEmpty()) {
            _state.update { it.copy(currentIndex = 0, positionMs = 0L, durationMs = 0L, errorMessage = null) }
            emitAudiobookProgress()
            playIndex(0, 0L)
        }
    }

    override fun skipPrevious() {
        val s = _state.value
        userPaused = false
        if (s.positionMs > 4_000L) {
            seekTo(0L)
            return
        }
        val prevIdx = s.currentIndex - 1
        if (prevIdx in s.queue.indices) {
            _state.update { it.copy(currentIndex = prevIdx, positionMs = 0L, durationMs = 0L, errorMessage = null) }
            emitAudiobookProgress()
            playIndex(prevIdx, 0L)
        } else {
            seekTo(0L)
        }
    }

    override fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        AudioPlaybackEngine.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
    }

    override fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        AudioPlaybackEngine.setPlaybackSpeed(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    override fun startSleepTimer(durationMs: Long) {
        sleepTimerJob?.cancel()
        if (durationMs <= 0L) {
            _state.update { it.copy(sleepTimerRemainingMs = null, sleepAtChapterEnd = false) }
            return
        }
        _state.update { it.copy(sleepTimerRemainingMs = durationMs, sleepAtChapterEnd = false) }
        sleepTimerJob = scope.launch {
            var remaining = durationMs
            while (remaining > 0L && isActive) {
                delay(1_000L)
                remaining = (remaining - 1_000L).coerceAtLeast(0L)
                _state.update { it.copy(sleepTimerRemainingMs = remaining) }
            }
            if (isActive) {
                userPaused = true
                AudioPlaybackEngine.pause()
                emitAudiobookProgress()
                _state.update { it.copy(isPlaying = false, sleepTimerRemainingMs = null) }
            }
        }
    }

    override fun startSleepTimerEndOfChapter() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _state.update { it.copy(sleepTimerRemainingMs = null, sleepAtChapterEnd = true) }
    }

    override fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _state.update { it.copy(sleepTimerRemainingMs = null, sleepAtChapterEnd = false) }
    }

    override fun stop() {
        emitAudiobookProgress()
        resolveJob?.cancel()
        recoveryJob?.cancel()
        lookAheadJob?.cancel()
        autoplayJob?.cancel()
        sleepTimerJob?.cancel()
        activeEngineTrackId = null
        activeDomain = null
        lastSavedAudiobookBucket = -1L
        troubleRetriesForTrack = 0
        currentTrackStarted = false
        isStale = false
        userPaused = false
        failStreak = 0
        AudioPlaybackEngine.stop()
        _state.value = AudioPlaybackState()
    }

    override fun release() {
        stop()
    }

    private fun handleTrackEnded() {
        val s = _state.value
        if (s.sleepAtChapterEnd) {
            userPaused = true
            AudioPlaybackEngine.pause()
            emitAudiobookProgress()
            _state.update { it.copy(isPlaying = false, sleepAtChapterEnd = false) }
            return
        }
        when {
            s.repeatMode == AudioRepeatMode.ONE && s.currentIndex in s.queue.indices -> {
                playIndex(s.currentIndex, 0L)
            }
            s.currentIndex + 1 in s.queue.indices -> {
                val nextIdx = s.currentIndex + 1
                _state.update { it.copy(currentIndex = nextIdx, positionMs = 0L, durationMs = 0L) }
                emitAudiobookProgress()
                playIndex(nextIdx, 0L)
            }
            s.repeatMode == AudioRepeatMode.ALL && s.queue.isNotEmpty() -> {
                _state.update { it.copy(currentIndex = 0, positionMs = 0L, durationMs = 0L) }
                playIndex(0, 0L)
            }
            s.autoplayEnabled && autoplayExtensionProvider != null -> {
                val current = s.currentTrack
                val provider = autoplayExtensionProvider
                if (current != null && provider != null && current.domain == AudioDomain.MUSIC) {
                    autoplayJob?.cancel()
                    autoplayJob = scope.launch {
                        val more = try {
                            val seenIds = _state.value.queue.mapTo(HashSet()) { it.id }
                            provider(current, seenIds)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            emptyList()
                        }
                        if (more.isNotEmpty()) {
                            extendQueue(more, asAutoAdded = true)
                            val updated = _state.value
                            val nextIdx = updated.currentIndex + 1
                            if (nextIdx in updated.queue.indices) {
                                _state.update { it.copy(currentIndex = nextIdx, positionMs = 0L, durationMs = 0L) }
                                playIndex(nextIdx, 0L)
                                return@launch
                            }
                        }
                        _state.update { it.copy(isPlaying = false) }
                    }
                } else {
                    _state.update { it.copy(isPlaying = false) }
                }
            }
            else -> {
                _state.update { it.copy(isPlaying = false) }
            }
        }
    }

    private fun handleEngineTrouble(trackId: String, resumePosMs: Long) {
        if (activeEngineTrackId != trackId) return
        val current = _state.value.currentTrack ?: return
        if (current.id != trackId) return

        if (userPaused) {
            isStale = true
            return
        }

        val maxRetries = if (currentTrackStarted) 4 else 2
        if (troubleRetriesForTrack < maxRetries) {
            troubleRetriesForTrack++
            val attempt = troubleRetriesForTrack
            cacheInvalidator?.invoke(trackId)
            recoveryJob?.cancel()
            _state.update { it.copy(isPlaying = false, errorMessage = null) }
            recoveryJob = scope.launch {
                val backoffMs = when (attempt) {
                    1 -> 1_500L
                    2 -> 3_000L
                    3 -> 5_000L
                    else -> 8_000L
                }
                delay(backoffMs)
                val resolver = lazyTrackResolver
                val resolved = if (resolver != null) {
                    try {
                        resolver(current.copy(streamUrl = "yt:$trackId"))
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }
                } else {
                    null
                }
                if (resolved != null && !needsResolution(resolved.streamUrl)) {
                    updateTrackStream(resolved.id, resolved.streamUrl, resolved.headers)
                    activeEngineTrackId = resolved.id
                    val info = resolved.toAudioTrackInfo()
                    AudioPlaybackEngine.setPlaybackSpeed(_state.value.playbackSpeed)
                    AudioPlaybackEngine.play(
                        track = info,
                        queue = listOf(info),
                        startPositionMs = resumePosMs.coerceAtLeast(0L),
                    )
                } else {
                    handleUnrecoverableTrackFailure()
                }
            }
        } else {
            handleUnrecoverableTrackFailure()
        }
    }

    private fun handleUnrecoverableTrackFailure() {
        failStreak++
        if (failStreak >= MAX_FAIL_STREAK) {
            AudioPlaybackEngine.markRecoveryFailed()
            _state.update {
                it.copy(
                    isPlaying = false,
                    errorMessage = "Playback failed after $MAX_FAIL_STREAK consecutive tracks. Check your connection and try again.",
                )
            }
            return
        }
        val curState = _state.value
        val nextIdx = curState.currentIndex + 1
        if (nextIdx in curState.queue.indices) {
            recoveryJob?.cancel()
            recoveryJob = scope.launch {
                delay(FAIL_BACKOFF_STEP_MS * failStreak)
                _state.update { it.copy(currentIndex = nextIdx, positionMs = 0L, durationMs = 0L) }
                playIndex(nextIdx, 0L)
            }
        } else {
            _state.update { it.copy(isPlaying = false, errorMessage = "Unable to play track.") }
        }
    }

    private fun playIndex(index: Int, startPositionMs: Long) {
        resolveJob?.cancel()
        recoveryJob?.cancel()
        lookAheadJob?.cancel()
        troubleRetriesForTrack = 0
        currentTrackStarted = false
        isStale = false
        val initial = _state.value.queue.getOrNull(index) ?: return
        resolveJob = scope.launch {
            val resolved = if (needsResolution(initial.streamUrl)) {
                val resolver = lazyTrackResolver
                if (resolver != null) {
                    try {
                        resolver(initial)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }
                } else {
                    null
                }
            } else {
                initial
            }

            if (resolved == null || needsResolution(resolved.streamUrl) || resolved.streamUrl.isBlank()) {
                handleUnrecoverableTrackFailure()
                return@launch
            }

            if (resolved !== initial) {
                updateTrackStream(resolved.id, resolved.streamUrl, resolved.headers)
            }

            activeEngineTrackId = resolved.id
            val info = resolved.toAudioTrackInfo()
            _state.update { it.copy(errorMessage = null) }
            AudioPlaybackEngine.setPlaybackSpeed(_state.value.playbackSpeed)
            AudioPlaybackEngine.play(
                track = info,
                queue = listOf(info),
                startPositionMs = startPositionMs,
            )
            onTrackStartedListener?.invoke(resolved)

            scheduleLookAhead(index)
            maybeExtendAutoplay(resolved, index)
        }
    }

    private fun scheduleLookAhead(currentIndex: Int) {
        lookAheadJob?.cancel()
        val resolver = lazyTrackResolver ?: return
        val nextTrack = _state.value.queue.getOrNull(currentIndex + 1) ?: return
        if (!needsResolution(nextTrack.streamUrl)) return
        lookAheadJob = scope.launch {
            delay(LOOKAHEAD_DELAY_MS)
            try {
                val resolved = resolver(nextTrack)
                if (resolved != null && !needsResolution(resolved.streamUrl)) {
                    updateTrackStream(resolved.id, resolved.streamUrl, resolved.headers)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
    }

    private fun maybeExtendAutoplay(currentTrack: AudioTrackItem, currentIndex: Int) {
        val s = _state.value
        if (!s.autoplayEnabled || currentTrack.domain != AudioDomain.MUSIC) return
        if (currentIndex < s.queue.lastIndex - 1) return
        val provider = autoplayExtensionProvider ?: return
        autoplayJob?.cancel()
        autoplayJob = scope.launch {
            try {
                val seenIds = _state.value.queue.mapTo(HashSet()) { it.id }
                val more = provider(currentTrack, seenIds)
                if (more.isNotEmpty()) {
                    extendQueue(more, asAutoAdded = true)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
    }

    private fun needsResolution(url: String): Boolean =
        url.isBlank() || url.startsWith("yt:")

    private fun isUrlExpiringSoon(url: String, bufferMs: Long): Boolean {
        if (url.isBlank() || needsResolution(url)) return false
        val query = runCatching { URI(url).rawQuery }.getOrNull() ?: return false
        val expireParam = query.split('&')
            .firstOrNull { it.startsWith("expire=") }
            ?.substringAfter("expire=")
            ?.toLongOrNull()
            ?: return false
        val expireMs = expireParam * 1_000L
        return (expireMs - System.currentTimeMillis()) <= bufferMs
    }

    private fun AudioTrackItem.toAudioTrackInfo(): AudioTrackInfo = AudioTrackInfo(
        id = id,
        title = title,
        subtitle = subtitle,
        artworkUrl = artworkUrl,
        streamUrl = streamUrl,
        headers = headers,
        durationMs = 0L,
        kind = if (domain == AudioDomain.AUDIOBOOK) AudioKind.AUDIOBOOK else AudioKind.MUSIC,
        parentId = if (domain == AudioDomain.AUDIOBOOK) AUDIOBOOK_PARENT_ID else null,
    )
}
