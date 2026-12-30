package com.ivisystem.launcher.companion

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class PhoneSyncListenerService : NotificationListenerService() {

    private val musicPackages = setOf(
        BuildConfig.YTMUSIC_PKG,
        "app.rvx.android.apps.youtube.music",
        "app.revanced.android.apps.youtube.music",
        "com.google.android.apps.youtube.music"
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        connectNow(currentWsUrl.value, currentRoom.value)
        refreshMusicSession()
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val extras = sbn.notification.extras

        // 1. 神盾測速照相通知即時解析並推送給車機懸浮視窗
        if (pkg == BuildConfig.SPEEDCAM_PKG || pkg.contains("aegis", ignoreCase = true) || pkg.contains("speedcam", ignoreCase = true)) {
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val merged = "$title $text".trim()
            if (merged.isNotEmpty()) {
                val limit = Regex("限速\\s*(\\d{2,3})").find(merged)?.groupValues?.get(1)?.toIntOrNull() ?: 60
                val dist = Regex("(\\d{2,4})\\s*(公尺|m)").find(merged)?.groupValues?.get(1)?.toIntOrNull() ?: 250
                val camType = when {
                    merged.contains("區間") -> "section"
                    merged.contains("科技") -> "tech"
                    merged.contains("移動") -> "mobile"
                    else -> "fixed"
                }
                val payload = JSONObject().apply {
                    put("type", "radar:alert")
                    put("cameraLabel", if (title.isNotBlank()) title else "神盾測速提醒")
                    put("cameraType", camType)
                    put("limitKmh", limit)
                    put("distanceM", dist)
                    put("message", merged)
                }
                sendJson(payload)
                _lastStatus.value = "已推送神盾警示：$title"
            }
        }

        // 2. YT Music Advanced / ReVanced 曲目變更通知同步
        if (pkg in musicPackages) {
            refreshMusicSession()
        }
    }

    fun refreshMusicSession() {
        try {
            val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val component = ComponentName(this, PhoneSyncListenerService::class.java)
            val sessions = manager.getActiveSessions(component)
            val ytController = sessions.firstOrNull { it.packageName in musicPackages } ?: sessions.firstOrNull()
            activeMusicController = ytController ?: return

            val meta = ytController.metadata
            val playback = ytController.playbackState
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "YT Music Advanced"
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ytController.packageName
            val isPlaying = playback?.state == PlaybackState.STATE_PLAYING

            val msg = JSONObject().apply {
                put("type", "media:update")
                put("patch", JSONObject().apply {
                    put("trackTitle", title)
                    put("trackArtist", artist)
                    put("isPlaying", isPlaying)
                    put("source", "ytmusic")
                })
            }
            sendJson(msg)
            _lastTrack.value = "$title - $artist"
        } catch (_: SecurityException) {
            _lastStatus.value = "尚未授權通知讀取權限"
        }
    }

    companion object {
        private val client = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()

        private val mainHandler = Handler(Looper.getMainLooper())
        private var webSocket: WebSocket? = null
        private var shouldStayConnected = false
        private var activeMusicController: MediaController? = null
        private var locationManager: LocationManager? = null
        private var gpsListener: LocationListener? = null
        var instance: PhoneSyncListenerService? = null

        val currentWsUrl = MutableStateFlow(BuildConfig.DEFAULT_WS_URL)
        val currentRoom = MutableStateFlow("IVI140")

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected

        private val _gpsActive = MutableStateFlow(false)
        val gpsActive: StateFlow<Boolean> = _gpsActive

        private val _currentSpeedKmh = MutableStateFlow(0)
        val currentSpeedKmh: StateFlow<Int> = _currentSpeedKmh

        private val _lastStatus = MutableStateFlow("尚未連線至車機（請輸入車機畫面上的 ws:// 位址）")
        val lastStatus: StateFlow<String> = _lastStatus

        private val _lastTrack = MutableStateFlow("尚未偵測到 YT Music Advanced")
        val lastTrack: StateFlow<String> = _lastTrack

        private val reconnectRunnable = object : Runnable {
            override fun run() {
                if (shouldStayConnected && !_isConnected.value) {
                    openSocketInternal(currentWsUrl.value, currentRoom.value)
                }
            }
        }

        fun connectNow(url: String, room: String) {
            val cleanUrl = url.trim()
            val cleanRoom = room.trim().uppercase().ifBlank { "IVI140" }
            currentWsUrl.value = cleanUrl
            currentRoom.value = cleanRoom
            shouldStayConnected = true
            mainHandler.removeCallbacks(reconnectRunnable)
            openSocketInternal(cleanUrl, cleanRoom)
        }

        fun disconnect() {
            shouldStayConnected = false
            mainHandler.removeCallbacks(reconnectRunnable)
            webSocket?.close(1000, "user_disconnect")
            webSocket = null
            _isConnected.value = false
            _lastStatus.value = "已手動斷線"
        }

        private fun scheduleReconnect() {
            if (!shouldStayConnected) return
            mainHandler.removeCallbacks(reconnectRunnable)
            mainHandler.postDelayed(reconnectRunnable, 3000L)
        }

        private fun openSocketInternal(url: String, room: String) {
            if (!url.startsWith("ws://") && !url.startsWith("wss://")) {
                _lastStatus.value = "位址格式錯誤，需以 ws:// 或 wss:// 開頭"
                return
            }
            webSocket?.close(1000, "reconnect")
            _lastStatus.value = "正在連線至 $url ..."

            val sep = if (url.contains("?")) "&" else "?"
            val fullUrl = "$url${sep}room=$room&role=phone&name=PhoneCompanion"
            val req = try {
                Request.Builder().url(fullUrl).build()
            } catch (e: Exception) {
                _lastStatus.value = "網址無法解析：${e.message}"
                return
            }

            webSocket = client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    _isConnected.value = true
                    _lastStatus.value = "已連線至車機 ($url)"
                    instance?.refreshMusicSession()
                    sendGpsSpeed(_currentSpeedKmh.value)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    // 接收車機端發回的播放/暫停/上下首控制，直接操控手機上的 YT Music Advanced
                    try {
                        val json = JSONObject(text)
                        val ctrl = activeMusicController
                        when (json.optString("type")) {
                            "media:control" -> {
                                if (ctrl == null) return
                                when (json.optString("action")) {
                                    "play" -> ctrl.transportControls.play()
                                    "pause" -> ctrl.transportControls.pause()
                                    "next" -> ctrl.transportControls.skipToNext()
                                    "previous" -> ctrl.transportControls.skipToPrevious()
                                }
                            }
                            "state:media" -> {
                                if (ctrl == null || json.optString("from") != "ivi") return
                                val media = json.optJSONObject("media") ?: return
                                val shouldPlay = media.optBoolean("isPlaying", false)
                                val currentlyPlaying = ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
                                if (shouldPlay && !currentlyPlaying) ctrl.transportControls.play()
                                if (!shouldPlay && currentlyPlaying) ctrl.transportControls.pause()
                            }
                        }
                    } catch (_: Exception) {
                        // 忽略非 JSON 或無關封包
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    _isConnected.value = false
                    if (shouldStayConnected) {
                        _lastStatus.value = "連線中斷，3 秒後自動重連..."
                        scheduleReconnect()
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    _isConnected.value = false
                    _lastStatus.value = "連線失敗：${t.message ?: "請確認車機與手機在同一熱點"}（3 秒後重試）"
                    scheduleReconnect()
                }
            })
        }

        private fun sendJson(payload: JSONObject) {
            webSocket?.send(payload.toString())
        }

        fun sendGpsSpeed(speedKmh: Int) {
            _currentSpeedKmh.value = speedKmh
            val msg = JSONObject().apply {
                put("type", "radar:update")
                put("patch", JSONObject().apply {
                    put("activeFromPhone", true)
                    put("speedKmh", speedKmh)
                })
            }
            sendJson(msg)
        }

        fun sendTestAlert() {
            if (!_isConnected.value) {
                _lastStatus.value = "請先連線車機後再測試警示"
                return
            }
            val payload = JSONObject().apply {
                put("type", "radar:alert")
                put("cameraLabel", "固定測速（測試）")
                put("cameraType", "fixed")
                put("limitKmh", 60)
                put("distanceM", 250)
                put("message", "前方 250 公尺，固定測速照相，限速 60 公里")
            }
            sendJson(payload)
            _lastStatus.value = "已送出測試測速警示至車機"
        }

        @SuppressLint("MissingPermission")
        fun startGps(context: Context): Boolean {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                _lastStatus.value = "尚未授權 GPS 定位權限"
                return false
            }

            val mgr = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            locationManager = mgr
            stopGps()

            val listener = LocationListener { location: Location ->
                val speedKmh = if (location.hasSpeed()) {
                    (location.speed * 3.6f).toInt().coerceAtLeast(0)
                } else {
                    0
                }
                sendGpsSpeed(speedKmh)
            }
            gpsListener = listener

            try {
                if (mgr.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    mgr.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, listener, Looper.getMainLooper())
                }
                if (mgr.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    mgr.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 5f, listener, Looper.getMainLooper())
                }
                _gpsActive.value = true
                _lastStatus.value = "已開啟 GPS 即時車速推播"
                return true
            } catch (e: Exception) {
                _gpsActive.value = false
                _lastStatus.value = "啟動 GPS 失敗：${e.message}"
                return false
            }
        }

        fun stopGps() {
            val listener = gpsListener
            if (listener != null) {
                try {
                    locationManager?.removeUpdates(listener)
                } catch (_: Exception) {
                    // 忽略
                }
            }
            gpsListener = null
            _gpsActive.value = false
        }
    }
}
