package com.belal.warpvpn

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.crypto.KeyPair
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private var backend: GoBackend? = null
    private var currentTunnel: WarpTunnel? = null
    private var isConnected = false

    private lateinit var btnConnect: Button
    private lateinit var tvStatus: TextView
    private lateinit var spinnerServers: Spinner
    private lateinit var tvTimer: TextView
    private lateinit var tvIpInfo: TextView
    private lateinit var tvPing: TextView
    private lateinit var tvSpeed: TextView

    private var timerJob: Job? = null
    private var startTime: Long = 0L

    private val servers = listOf(
        "🌍 Cloudflare WARP - السريع (تلقائي)",
        "⚡ Cloudflare WARP - سيرفر بديل (تجاوز الحجب)",
        "📁 استيراد ملف إعدادات مخصص (.conf)"
    )

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            toggleVpn()
        } else {
            Toast.makeText(this, "يجب منح إذن الاتصال الآمن للبدء", Toast.LENGTH_SHORT).show()
        }
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            try {
                contentResolver.openInputStream(it)?.use { inputStream ->
                    val content = BufferedReader(InputStreamReader(inputStream)).readText()
                    Config.parse(BufferedReader(StringReader(content)))
                    saveCustomConfig(content)
                    spinnerServers.setSelection(2)
                    Toast.makeText(this, "تم استيراد الملف المخصص بنجاح!", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "ملف غير صالح: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Professional Dark UI Layout built programmatically
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0E14"))
            setPadding(48, 80, 48, 60)
        }

        // Top Bar: Title & Pro Badge
        val topLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tvTitle = TextView(this).apply {
            text = "MyWarp VPN"
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        }
        topLayout.addView(tvTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val tvBadge = TextView(this).apply {
            text = " PRO 🚀 "
            setTextColor(Color.parseColor("#FF6B00"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(Color.parseColor("#1F1A17"))
                setStroke(2, Color.parseColor("#FF6B00"))
            }
            setPadding(20, 10, 20, 10)
        }
        topLayout.addView(tvBadge)
        root.addView(topLayout)

        // Subtitle
        val tvSub = TextView(this).apply {
            text = "درع حماية فائق السرعة ومشفر بالكامل"
            setTextColor(Color.parseColor("#6B7280"))
            textSize = 13f
            setPadding(0, 8, 0, 30)
        }
        root.addView(tvSub)

        // Server Selector Spinner Card
        val spinnerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(Color.parseColor("#151921"))
                setStroke(2, Color.parseColor("#222834"))
            }
            setPadding(24, 16, 24, 16)
        }

        spinnerServers = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, servers)
            background = null
        }
        spinnerCard.addView(spinnerServers, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(spinnerCard)

        root.addView(Space(this), LinearLayout.LayoutParams(1, 0, 0.5f))

        // Big Connect Button (Centered)
        val btnContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

        btnConnect = Button(this).apply {
            text = "اتصال"
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            background = createCircleDrawable("#1A202C", "#FF6B00")
        }
        btnContainer.addView(btnConnect, LinearLayout.LayoutParams(480, 480))
        root.addView(btnContainer)

        // Status Text
        tvStatus = TextView(this).apply {
            text = "جاهز للاتصال الآمن"
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 30, 0, 10)
        }
        root.addView(tvStatus)

        // Connection Timer
        tvTimer = TextView(this).apply {
            text = "00:00:00"
            setTextColor(Color.parseColor("#34D399"))
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, 0, 0, 20)
        }
        root.addView(tvTimer)

        root.addView(Space(this), LinearLayout.LayoutParams(1, 0, 0.5f))

        // Professional Stats Grid (IP, Ping, Speed)
        val statsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(Color.parseColor("#151921"))
                setStroke(2, Color.parseColor("#222834"))
            }
            setPadding(30, 24, 30, 24)
        }

        val ipLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        tvIpInfo = TextView(this).apply {
            text = "🌐 عنوان IP: جارٍ الفحص..."
            setTextColor(Color.parseColor("#E5E7EB"))
            textSize = 13f
        }
        ipLayout.addView(tvIpInfo, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val btnRefreshIp = Button(this).apply {
            text = "🔄"
            textSize = 12f
            setBackgroundColor(Color.TRANSPARENT)
            setTextColor(Color.parseColor("#34D399"))
            setPadding(10, 0, 10, 0)
            setOnClickListener { fetchIpAndPingWithRetry(3) }
        }
        ipLayout.addView(btnRefreshIp)
        statsCard.addView(ipLayout, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        tvPing = TextView(this).apply {
            text = "⚡ سرعة الاستجابة (Ping): -- مـث"
            setTextColor(Color.parseColor("#E5E7EB"))
            textSize = 13f
            setPadding(0, 8, 0, 6)
        }
        statsCard.addView(tvPing)

        tvSpeed = TextView(this).apply {
            text = "📊 حالة الأمان: محمي بـ WireGuard 16KB"
            setTextColor(Color.parseColor("#E5E7EB"))
            textSize = 13f
            setPadding(0, 6, 0, 6)
        }
        statsCard.addView(tvSpeed)

        root.addView(statsCard)

        setContentView(root)

        // Check initial IP & Ping
        fetchIpAndPingWithRetry(3)

        btnConnect.setOnClickListener {
            val intent = VpnService.prepare(this)
            if (intent != null) vpnPermissionLauncher.launch(intent) else toggleVpn()
        }
    }

    private fun createCircleDrawable(fillHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fillHex))
            setStroke(12, Color.parseColor(strokeHex))
        }
    }

    private fun toggleVpn() {
        val selectedIndex = spinnerServers.selectedItemPosition
        btnConnect.isEnabled = false
        tvStatus.text = if (isConnected) "جاري قطع الاتصال..." else "جاري إنشاء نفق الاتصال المشفر..."

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (backend == null) backend = GoBackend(applicationContext)
                val activeBackend = backend!!
                val tunnel = currentTunnel ?: WarpTunnel("MyWarpTunnel").also { currentTunnel = it }

                if (isConnected) {
                    activeBackend.setState(tunnel, Tunnel.State.DOWN, null)
                    isConnected = false
                } else {
                    val configText = when (selectedIndex) {
                        0 -> getOrGenerateWarpConfig("162.159.192.1:2408")
                        1 -> getOrGenerateWarpConfig("162.159.193.10:2408")
                        else -> getCustomConfig() ?: throw Exception("يرجى اختيار ملف مخصص أو استيراده عبر خيار الملفات")
                    }
                    val config = Config.parse(BufferedReader(StringReader(configText)))
                    activeBackend.setState(tunnel, Tunnel.State.UP, config)
                    isConnected = true

                    // Add 2.5 seconds delay after tunnel establishment before fetching IP & Ping
                    delay(2500)
                }

                withContext(Dispatchers.Main) {
                    updateConnectionUI(isConnected)
                    fetchIpAndPingWithRetry(3)
                }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    isConnected = false
                    updateConnectionUI(false)
                    tvStatus.text = "خطأ في الاتصال: ${e.localizedMessage ?: e.message}"
                }
            } finally {
                withContext(Dispatchers.Main) { btnConnect.isEnabled = true }
            }
        }
    }

    private fun updateConnectionUI(connected: Boolean) {
        if (connected) {
            btnConnect.text = "متصل"
            btnConnect.background = createCircleDrawable("#064E3B", "#10B981")
            tvStatus.text = "متصل بأمان تام (مشفر)"
            tvStatus.setTextColor(Color.parseColor("#10B981"))
            spinnerServers.isEnabled = false
            tvTimer.visibility = View.VISIBLE
            startTimer()
        } else {
            btnConnect.text = "اتصال"
            btnConnect.background = createCircleDrawable("#1A202C", "#FF6B00")
            tvStatus.text = "جاهز للاتصال الآمن"
            tvStatus.setTextColor(Color.parseColor("#9CA3AF"))
            spinnerServers.isEnabled = true
            tvTimer.visibility = View.GONE
            stopTimer()
        }
    }

    private fun startTimer() {
        startTime = SystemClock.elapsedRealtime()
        timerJob?.cancel()
        timerJob = lifecycleScope.launch(Dispatchers.Main) {
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - startTime
                val seconds = (elapsed / 1000) % 60
                val minutes = (elapsed / (1000 * 60)) % 60
                val hours = (elapsed / (1000 * 60 * 60))
                tvTimer.text = String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
                delay(1000)
            }
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        tvTimer.text = "00:00:00"
    }

    private fun fetchIpAndPingWithRetry(retries: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            var success = false
            for (attempt in 1..retries) {
                try {
                    val start = System.currentTimeMillis()
                    val conn = (URL("http://ip-api.com/json/").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000
                        readTimeout = 4000
                    }
                    val latency = System.currentTimeMillis() - start
                    val response = conn.inputStream.bufferedReader().readText()
                    val json = JSONObject(response)
                    val ip = json.optString("query", "غير معروف")
                    val country = json.optString("country", "غير معروف")
                    val isp = json.optString("isp", "غير معروف")

                    withContext(Dispatchers.Main) {
                        tvIpInfo.text = "🌐 عنوان IP: $ip ($country)"
                        tvPing.text = "⚡ سرعة الاستجابة (Ping): $latency مـث"
                        tvSpeed.text = "🏢 المزود: $isp"
                    }
                    success = true
                    break
                } catch (e: Exception) {
                    if (attempt < retries) {
                        delay(1500)
                    }
                }
            }

            if (!success) {
                // Fallback to Cloudflare trace if ip-api fails
                try {
                    val start = System.currentTimeMillis()
                    val conn = (URL("https://1.1.1.1/cdn-cgi/trace").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000
                        readTimeout = 4000
                    }
                    val latency = System.currentTimeMillis() - start
                    val text = conn.inputStream.bufferedReader().readText()
                    var ip = "غير معروف"
                    text.lines().forEach { line ->
                        if (line.startsWith("ip=")) {
                            ip = line.substringAfter("ip=")
                        }
                    }

                    withContext(Dispatchers.Main) {
                        tvIpInfo.text = "🌐 عنوان IP: $ip (Cloudflare)"
                        tvPing.text = "⚡ سرعة الاستجابة (Ping): $latency مـث"
                        tvSpeed.text = "🏢 المزود: Cloudflare WARP"
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        tvIpInfo.text = "🌐 عنوان IP: يتعذر الجلب (اضغط 🔄)"
                        tvPing.text = "⚡ سرعة الاستجابة (Ping): -- مـث"
                    }
                }
            }
        }
    }

    private fun resolveDohOrFallback(hostname: String): String {
        // Try DoH via Cloudflare or Google JSON API
        try {
            val url = URL("https://cloudflare-dns.com/dns-query?name=$hostname&type=A")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                setRequestProperty("Accept", "application/dns-json")
                connectTimeout = 4000
                readTimeout = 4000
            }
            val res = conn.inputStream.bufferedReader().readText()
            val json = JSONObject(res)
            val answers = json.getJSONArray("Answer")
            for (i in 0 until answers.length()) {
                val ans = answers.getJSONObject(i)
                if (ans.getInt("type") == 1) { // A record
                    val ip = ans.getString("data")
                    if (!ip.isNullOrEmpty()) return ip
                }
            }
        } catch (_: Exception) {}

        // Fallback to direct well-known Cloudflare API IPs if DoH fails or is blocked
        if (hostname == "api.cloudflareclient.com") {
            return "162.159.192.1"
        }
        return hostname
    }

    private fun getOrGenerateWarpConfig(endpoint: String): String {
        val prefs = getSharedPreferences("warp_prefs", Context.MODE_PRIVATE)
        var privKey = prefs.getString("warp_priv_key", null)
        var addressV4 = prefs.getString("warp_ipv4", null)
        var addressV6 = prefs.getString("warp_ipv6", null)
        var peerPubKey = prefs.getString("warp_peer_pub", null)

        if (privKey == null || addressV4 == null || peerPubKey == null) {
            val keyPair = KeyPair()
            privKey = keyPair.privateKey.toBase64()
            val pubKey = keyPair.publicKey.toBase64()

            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")

            val payload = JSONObject().apply {
                put("key", pubKey)
                put("install_id", "")
                put("fcm_token", "")
                put("tos", sdf.format(Date()))
                put("model", "Android")
                put("serial_number", "")
                put("locale", "en_US")
            }

            val resolvedHost = resolveDohOrFallback("api.cloudflareclient.com")
            val targetUrl = "https://$resolvedHost/v0a2483/reg"
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", "okhttp/3.12.1")
                setRequestProperty("CF-Client-Version", "a-6.33-2483")
                // If using direct IP for SNI/Host bypass
                setRequestProperty("Host", "api.cloudflareclient.com")
                connectTimeout = 15000
                readTimeout = 15000
                doOutput = true
            }

            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            val configObj = json.getJSONObject("config")
            val interfaceObj = configObj.getJSONObject("interface").getJSONObject("addresses")
            addressV4 = interfaceObj.getString("v4")
            addressV6 = interfaceObj.getString("v6")
            peerPubKey = configObj.getJSONArray("peers").getJSONObject(0).getString("public_key")

            prefs.edit()
                .putString("warp_priv_key", privKey)
                .putString("warp_ipv4", addressV4)
                .putString("warp_ipv6", addressV6)
                .putString("warp_peer_pub", peerPubKey)
                .apply()
        }

        return "[Interface]\nPrivateKey = $privKey\nAddress = $addressV4/32, $addressV6/128\nDNS = 1.1.1.1, 1.0.0.1\nMTU = 1280\n\n[Peer]\nPublicKey = $peerPubKey\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = $endpoint"
    }

    private fun saveCustomConfig(config: String) {
        getSharedPreferences("warp_prefs", Context.MODE_PRIVATE).edit().putString("custom_wg_config", config).apply()
    }

    private fun getCustomConfig(): String? {
        return getSharedPreferences("warp_prefs", Context.MODE_PRIVATE).getString("custom_wg_config", null)
    }

    inner class WarpTunnel(private val tunnelName: String) : Tunnel {
        override fun getName(): String = tunnelName
        override fun onStateChange(newState: Tunnel.State) {}
    }
}
