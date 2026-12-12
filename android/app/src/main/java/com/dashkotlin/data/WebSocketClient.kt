package com.dashkotlin.data

import android.os.Handler
import android.os.Looper
import okhttp3.*
import java.util.concurrent.TimeUnit

class TelemetryWebSocketClient(
    private val onMessage: (String) -> Unit,
    private val onConnected: () -> Unit,
    private val onDisconnected: () -> Unit,
    private val onError: (String) -> Unit,
    private val languageProvider: () -> AppLanguage = { AppLanguage.systemDefault() }
) {
    private fun strings(): AppStrings = AppStrings.forLanguage(languageProvider())
    companion object {
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .pingInterval(10, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build()
        }

        fun normalizeUrl(raw: String, defaultPort: Int = 5069): String {
            var s = raw.trim()
            if (s.startsWith("ws://", ignoreCase = true)) {
                s = s.substring(5)
            } else if (s.startsWith("wss://", ignoreCase = true)) {
                s = s.substring(6)
            } else if (s.startsWith("http://", ignoreCase = true)) {
                s = s.substring(7)
            } else if (s.startsWith("https://", ignoreCase = true)) {
                s = s.substring(8)
            }
            s = s.trimEnd('/')
            if (!s.contains(":")) {
                s = "$s:$defaultPort"
            }
            return "ws://$s"
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var webSocket: WebSocket? = null
    private var isExplicitlyClosed = false
    private var serverIp: String = ""
    private var currentGeneration: Long = 0L
    private var reconnectRunnable: Runnable? = null

    val isConnected: Boolean
        get() = webSocket != null && !isExplicitlyClosed

    fun connect(ip: String) {
        serverIp = ip.trim()
        isExplicitlyClosed = false
        cancelReconnect()
        currentGeneration++
        doConnect(currentGeneration)
    }

    private fun doConnect(gen: Long) {
        if (isExplicitlyClosed || gen != currentGeneration) return

        webSocket?.cancel()
        webSocket = null

        val wsUrl = try {
            normalizeUrl(serverIp)
        } catch (e: Exception) {
            mainHandler.post {
                onError(strings().fmt(strings().wsInvalidAddress, e.message))
                onDisconnected()
            }
            return
        }

        val request = try {
            Request.Builder()
                .url(wsUrl)
                .build()
        } catch (e: Exception) {
            mainHandler.post {
                onError(strings().fmt(strings().wsBadUrl, wsUrl, e.message))
                onDisconnected()
            }
            return
        }

        webSocket = sharedClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (gen != currentGeneration || isExplicitlyClosed) {
                    ws.cancel()
                    return
                }
                mainHandler.post {
                    if (gen == currentGeneration && !isExplicitlyClosed) {
                        cancelReconnect()
                        onConnected()
                    }
                }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (gen != currentGeneration || isExplicitlyClosed) return
                mainHandler.post {
                    if (gen == currentGeneration && !isExplicitlyClosed) {
                        onMessage(text)
                    }
                }
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (gen != currentGeneration) return
                mainHandler.post {
                    if (gen == currentGeneration) {
                        webSocket = null
                        onDisconnected()
                        if (!isExplicitlyClosed) {
                            scheduleReconnect(gen)
                        }
                    }
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (gen != currentGeneration) return
                mainHandler.post {
                    if (gen == currentGeneration) {
                        webSocket = null
                        val s = strings()
                        val msg = when {
                            t is java.net.ConnectException -> s.fmt(s.wsConnectFailed, serverIp)
                            t is java.net.SocketTimeoutException -> s.fmt(s.wsTimeout, serverIp)
                            t is java.net.UnknownHostException -> s.fmt(s.wsHostNotFound, serverIp)
                            else -> t.message ?: s.wsConnectionError
                        }
                        onError(msg)
                        onDisconnected()
                        if (!isExplicitlyClosed) {
                            scheduleReconnect(gen)
                        }
                    }
                }
            }
        })
    }

    fun send(text: String): Boolean {
        return webSocket?.send(text) ?: false
    }

    private fun scheduleReconnect(gen: Long) {
        if (isExplicitlyClosed || gen != currentGeneration) return
        cancelReconnect()
        val runnable = Runnable {
            if (!isExplicitlyClosed && gen == currentGeneration) {
                doConnect(gen)
            }
        }
        reconnectRunnable = runnable
        mainHandler.postDelayed(runnable, 3500)
    }

    private fun cancelReconnect() {
        reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        reconnectRunnable = null
    }

    fun disconnect() {
        isExplicitlyClosed = true
        currentGeneration++
        cancelReconnect()
        webSocket?.cancel()
        webSocket = null
    }
}
