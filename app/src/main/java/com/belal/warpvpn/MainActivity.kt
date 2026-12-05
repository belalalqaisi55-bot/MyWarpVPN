package com.belal.warpvpn

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.belal.warpvpn.databinding.ActivityMainBinding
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

    private lateinit var binding: ActivityMainBinding
    private lateinit var backend: GoBackend
    private var currentTunnel: WarpTunnel? = null
    private var isConnected = false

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
                    binding.spinnerServers.setSelection(2)
                    Toast.makeText(this, "تم حفظ الملف المخصص بنجاح", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "ملف غير صالح: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        backend = GoBackend(this)

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, servers)
        binding.spinnerServers.adapter = adapter

        binding.btnImport.setOnClickListener {
            filePickerLauncher.launch(arrayOf("*/*"))
        }

        binding.btnConnect.setOnClickListener {
            val intent = VpnService.prepare(this)
            if (intent != null) {
                vpnPermissionLauncher.launch(intent)
            } else {
                toggleVpn()
            }
        }
    }

    private fun toggleVpn() {
        val selectedIndex = binding.spinnerServers.selectedItemPosition
        binding.btnConnect.isEnabled = false
        binding.tvStatus.text = if (isConnected) "جاري قطع الاتصال..." else "جاري تجهيز الخادم والاتصال..."

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val tunnel = currentTunnel ?: WarpTunnel("MyWarpTunnel").also { currentTunnel = it }

                if (isConnected) {
                    backend.setState(tunnel, Tunnel.State.DOWN, null)
                    isConnected = false
                } else {
                    val configText = when (selectedIndex) {
                        0 -> getOrGenerateWarpConfig("162.159.192.1:2408")
                        1 -> getOrGenerateWarpConfig("162.159.193.10:2408")
                        else -> getCustomConfig() ?: throw Exception("يرجى استيراد ملف .conf أولاً")
                    }
                    val config = Config.parse(BufferedReader(StringReader(configText)))
                    backend.setState(tunnel, Tunnel.State.UP, config)
                    isConnected = true
                }

                withContext(Dispatchers.Main) {
                    updateConnectionUI(isConnected)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isConnected = false
                    updateConnectionUI(false)
                    Toast.makeText(this@MainActivity, "تعذر الاتصال: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                withContext(Dispatchers.Main) {
                    binding.btnConnect.isEnabled = true
                }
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
            val tos = sdf.format(Date())

            val payload = JSONObject().apply {
                put("key", pubKey)
                put("install_id", "")
                put("fcm_token", "")
                put("tos", tos)
                put("model", "Android")
                put("serial_number", "")
                put("locale", "en_US")
            }

            val url = URL("https://cloudflareclient.com")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", "okhttp/3.12.1")
                connectTimeout = 15000
                readTimeout = 15000
                doOutput = true
            }

            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val responseText = conn.inputStream.bufferedReader().readText()
            val json = JSONObject(responseText)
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

        return """
            [Interface]
            PrivateKey = $privKey
            Address = $addressV4/32, $addressV6/128
            DNS = 1.1.1.1, 1.0.0.1
            MTU = 1280

            [Peer]
            PublicKey = $peerPubKey
            AllowedIPs = 0.0.0.0/0, ::/0
            Endpoint = $endpoint
        """.trimIndent()
    }

    private fun updateConnectionUI(connected: Boolean) {
        if (connected) {
            binding.btnConnect.text = "متصل"
            binding.btnConnect.strokeColor = ColorStateList.valueOf(Color.parseColor("#10B981"))
            binding.btnConnect.setBackgroundColor(Color.parseColor("#064E3B"))
            binding.tvStatus.text = "متصل بنجاح ومشفّر"
            binding.tvStatus.setTextColor(Color.parseColor("#10B981"))
            binding.spinnerServers.isEnabled = false
        } else {
            binding.btnConnect.text = "اتصال"
            binding.btnConnect.strokeColor = ColorStateList.valueOf(Color.parseColor("#FF6B00"))
            binding.btnConnect.setBackgroundColor(Color.parseColor("#1F242D"))
            binding.tvStatus.text = "جاهز للاتصال"
            binding.tvStatus.setTextColor(Color.parseColor("#9CA3AF"))
            binding.spinnerServers.isEnabled = true
        }
    }

    private fun saveCustomConfig(config: String) {
        getSharedPreferences("warp_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("custom_wg_config", config)
            .apply()
    }

    private fun getCustomConfig(): String? {
        return getSharedPreferences("warp_prefs", Context.MODE_PRIVATE)
            .getString("custom_wg_config", null)
    }

    inner class WarpTunnel(private val tunnelName: String) : Tunnel {
        override fun getName(): String = tunnelName
        override fun onStateChange(newState: Tunnel.State) {}
    }
}
