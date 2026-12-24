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
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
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
        "🌍 Cloudflare WARP - سيرفر 1 (162.159.192.1)",
        "⚡ Cloudflare WARP - سيرفر 2 (162.159.193.1)",
        "🚀 Cloudflare WARP - سيرفر 3 (188.114.96.1)",
        "🔥 Cloudflare WARP - سيرفر 4 (188.114.97.1)",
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
                    spinnerServers.setSelection(4)
                    Toast.makeText(this, "تم استيراد الملف المخصص بنجاح!", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "ملف غير صالح: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            // Professional Dark UI Layout built programmatically
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#0B0E14"))
                setPadding(48, 60, 48, 40)
            }

            // Top Bar: Title & Pro Badge
            val topLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val tvTitle = TextView(this).apply {
                text = "MyWarp VPN"
                setTextColor(Color.WHITE)
                textSize = 24f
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
                text = "اتصال ذاتي مشفر بدون تسجيل مسبق"
                setTextColor(Color.parseColor("#6B7280"))
                textSize = 12f
                setPadding(0, 6, 0, 20)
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
                setPadding(24, 12, 24, 12)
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

            root.addView(Space(this), LinearLayout.LayoutParams(1, 0, 0.3f))

            // Big Connect Button (Centered)
            val btnContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }

            btnConnect = Button(this).apply {
                text = "اتصال"
                setTextColor(Color.WHITE)
                textSize = 24f
                typeface = Typeface.DEFAULT_BOLD
                background = createCircleDrawable("#1A202C", "#FF6B00")
            }
            btnContainer.addView(btnConnect, LinearLayout.LayoutParams(420, 420))
            root.addView(btnContainer)

            // Status Text
            tvStatus = TextView(this).apply {
                text = "جاهز للاتصال الآمن"
                setTextColor(Color.parseColor("#9CA3AF"))
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(0, 20, 0, 8)
            }
            root.addView(tvStatus)

            // Connection Timer
            tvTimer = TextView(this).apply {
                text = "00:00:00"
                setTextColor(Color.parseColor("#34D399"))
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                visibility = View.GONE
                setPadding(0, 0, 0, 15)
            }
            root.addView(tvTimer)

            root.addView(Space(this), LinearLayout.LayoutParams(1, 0, 0.3f))

            // Professional Stats Grid (IP, Ping, Speed)
            val statsCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 20f
                    setColor(Color.parseColor("#151921"))
                    setStroke(2, Color.parseColor("#222834"))
                }
                setPadding(24, 16, 24, 16)
            }

            val ipLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            tvIpInfo = TextView(this).apply {
                text = "🌐 عنوان IP: جارٍ الفحص..."
                setTextColor(Color.parseColor("#E5E7EB"))
                textSize = 12f
            }
            ipLayout.addView(tvIpInfo, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val btnRefreshIp = Button(this).apply {
                text = "🔄"
                textSize = 11f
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
                textSize = 12f
                setPadding(0, 6, 0, 4)
            }
            statsCard.addView(tvPing)

            tvSpeed = TextView(this).apply {
                text = "📊 حالة الأمان: محمي بـ WireGuard الذاتي"
                setTextColor(Color.parseColor("#E5E7EB"))
                textSize = 12f
                setPadding(0, 4, 0, 4)
            }
            statsCard.addView(tvSpeed)

            root.addView(statsCard)

            setContentView(root)

            // Check initial IP & Ping safely
            fetchIpAndPingWithRetry(3)

            spinnerServers.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                    if (position == 4) {
                        filePickerLauncher.launch(arrayOf("*/*"))
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>) {}
            }

            btnConnect.setOnClickListener {
                val intent = VpnService.prepare(this)
                if (intent != null) vpnPermissionLauncher.launch(intent) else toggleVpn()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "خطأ في تهيئة التطبيق: ${e.message}", Toast.LENGTH_LONG).show()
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
        tvStatus.text = if (isConnected) "جاري قطع الاتصال..." else "جاري تفعيل نفق الحماية الذاتي..."

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (backend == null) backend = GoBackend(applicationContext)
                val activeBackend = backend!!
                val tunnel = currentTunnel ?: WarpTunnel("MyWarpTunnel").also { currentTunnel = it }

                if (isConnected) {
                    activeBackend.setState(tunnel, Tunnel.State.DOWN, null)
                    isConnected = false
                } else {
                    val endpoint = when (selectedIndex) {
                        0 -> "162.159.192.1:2408"
                        1 -> "162.159.193.1:2408"
                        2 -> "188.114.96.1:2408"
                        3 -> "188.114.97.1:2408"
                        else -> "162.159.192.1:2408"
                    }

                    val configText = if (selectedIndex == 4) {
                        getCustomConfig() ?: throw Exception("يرجى اختيار ملف .conf صالح للاستيراد")
                    } else {
                        getOrGenerateSelfContainedWarpConfig(endpoint)
                    }

                    val config = Config.parse(BufferedReader(StringReader(configText)))
                    activeBackend.setState(tunnel, Tunnel.State.UP, config)
                    isConnected = true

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
            tvStatus.text = "متصل بأمان تام (مشفر ذاتياً)"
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
                        connectTimeout = 3000
                        readTimeout = 3000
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
                        delay(1000)
                    }
                }
            }

            if (!success) {
                try {
                    val start = System.currentTimeMillis()
                    val conn = (URL("https://1.1.1.1/cdn-cgi/trace").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 3000
                        readTimeout = 3000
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
                        tvIpInfo.text = "🌐 عنوان IP: غير متصل (اضغط 🔄)"
                        tvPing.text = "⚡ سرعة الاستجابة (Ping): -- مـث"
                    }
                }
            }
        }
    }

    private fun getOrGenerateSelfContainedWarpConfig(endpoint: String): String {
        val prefs = getSharedPreferences("warp_prefs", Context.MODE_PRIVATE)
        var privKey = prefs.getString("self_priv_key", null)

        if (privKey == null) {
            val keyPair = KeyPair()
            privKey = keyPair.privateKey.toBase64()
            prefs.edit().putString("self_priv_key", privKey).apply()
        }

        val peerPublicKey = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo="
        val addressV4 = "172.16.0.2"

        return "[Interface]\nPrivateKey = $privKey\nAddress = $addressV4/32\nDNS = 1.1.1.1, 1.0.0.1\nMTU = 1280\n\n[Peer]\nPublicKey = $peerPublicKey\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = $endpoint"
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
