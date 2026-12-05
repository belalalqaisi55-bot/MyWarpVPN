package com.belal.warpvpn

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.crypto.KeyPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class MainActivity : AppCompatActivity() {

    private var backend: GoBackend? = null
    private var currentTunnel: WarpTunnel? = null
    private var isConnected = false

    private lateinit var btnConnect: Button
    private lateinit var tvStatus: TextView
    private lateinit var spinnerServers: Spinner

    private val servers = listOf(
        "Cloudflare WARP - السريع (تلقائي)",
        "Cloudflare WARP - سيرفر 2 (تجاوز الحجب)",
        "ملف إعدادات مخصص (.conf)"
    )

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            toggleVpn()
        } else {
            Toast.makeText(this, "يجب منح إذن الـ VPN للاتصال", Toast.LENGTH_SHORT).show()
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
                    Toast.makeText(this, "تم حفظ الملف المخصص بنجاح", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "ملف غير صالح: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#0F1115"))
            setPadding(60, 120, 60, 80)
        }

        val tvTitle = TextView(this).apply {
            text = "MyWarp VPN"
            setTextColor(Color.WHITE)
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        root.addView(tvTitle)

        val tvSub = TextView(this).apply {
            text = "اتصال مشفّر ومجاني بالكامل"
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 60)
        }
        root.addView(tvSub)

        spinnerServers = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, servers)
            setBackgroundColor(Color.parseColor("#1A1D24"))
            setPadding(24, 24, 24, 24)
        }
        root.addView(spinnerServers, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        root.addView(Space(this), LinearLayout.LayoutParams(1, 0, 1f))

        btnConnect = Button(this).apply {
            text = "اتصال"
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            background = createCircleDrawable("#1F242D", "#FF6B00")
        }
        root.addView(btnConnect, LinearLayout.LayoutParams(520, 520))

        tvStatus = TextView(this).apply {
            text = "جاهز للاتصال"
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 50, 0, 0)
        }
        root.addView(tvStatus)

        root.addView(Space(this), LinearLayout.LayoutParams(1, 0, 1f))

        val btnImport = Button(this).apply {
            text = "استيراد ملف خارجي (.conf)"
            setTextColor(Color.WHITE)
            textSize = 14f
            setBackgroundColor(Color.parseColor("#1F242D"))
            setPadding(30, 35, 30, 35)
        }
        root.addView(btnImport, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)

        btnImport.setOnClickListener { filePickerLauncher.launch(arrayOf("*/*")) }
        btnConnect.setOnClickListener {
            val intent = VpnService.prepare(this)
            if (intent != null) vpnPermissionLauncher.launch(intent) else toggleVpn()
        }
    }

    private fun createCircleDrawable(fillHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fillHex))
            setStroke(10, Color.parseColor(strokeHex))
        }
    }

    private fun toggleVpn() {
        val selectedIndex = spinnerServers.selectedItemPosition
        btnConnect.isEnabled = false
        tvStatus.text = if (isConnected) "جاري قطع الاتصال..." else "جاري تجهيز الخادم والاتصال..."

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
                        else -> getCustomConfig() ?: throw Exception("يرجى استيراد ملف .conf أولاً")
                    }
                    val config = Config.parse(BufferedReader(StringReader(configText)))
                    activeBackend.setState(tunnel, Tunnel.State.UP, config)
                    isConnected = true
                }

                withContext(Dispatchers.Main) { updateConnectionUI(isConnected) }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    isConnected = false
                    updateConnectionUI(false)
                    tvStatus.text = "خطأ: ${e.localizedMessage ?: e.message}"
                }
            } finally {
                withContext(Dispatchers.Main) { btnConnect.isEnabled = true }
            }
        }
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

            val conn = (URL("https://api.cloudflareclient.com/v0a2483/reg").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", "okhttp/3.12.1")
                setRequestProperty("CF-Client-Version", "a-6.33-2483")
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

    private fun updateConnectionUI(connected: Boolean) {
        if (connected) {
            btnConnect.text = "متصل"
            btnConnect.background = createCircleDrawable("#064E3B", "#10B981")
            tvStatus.text = "متصل بنجاح ومشفّر"
            tvStatus.setTextColor(Color.parseColor("#10B981"))
            spinnerServers.isEnabled = false
        } else {
            btnConnect.text = "اتصال"
            btnConnect.background = createCircleDrawable("#1F242D", "#FF6B00")
            tvStatus.text = "جاهز للاتصال"
            tvStatus.setTextColor(Color.parseColor("#9CA3AF"))
            spinnerServers.isEnabled = true
        }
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
