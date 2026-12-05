package com.belal.warpvpn

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.VpnService
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.belal.warpvpn.databinding.ActivityMainBinding
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.StringReader

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var backend: GoBackend
    private var currentTunnel: WarpTunnel? = null
    private var isConnected = false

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
                    saveConfig(content)
                    updateConfigUI()
                    Toast.makeText(this, "تم حفظ ملف الإعدادات بنجاح", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "ملف إعدادات غير صالح: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        backend = GoBackend(this)
        updateConfigUI()

        binding.btnImport.setOnClickListener {
            filePickerLauncher.launch(arrayOf("*/*"))
        }

        binding.btnConnect.setOnClickListener {
            val savedConfig = getSavedConfig()
            if (savedConfig.isNullOrEmpty()) {
                Toast.makeText(this, "يرجى استيراد ملف .conf أولاً", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val intent = VpnService.prepare(this)
            if (intent != null) {
                vpnPermissionLauncher.launch(intent)
            } else {
                toggleVpn()
            }
        }
    }

    private fun toggleVpn() {
        val configText = getSavedConfig() ?: return
        binding.btnConnect.isEnabled = false
        binding.tvStatus.text = if (isConnected) "جاري قطع الاتصال..." else "جاري الاتصال..."

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val config = Config.parse(BufferedReader(StringReader(configText)))
                val tunnel = currentTunnel ?: WarpTunnel("MyWarpTunnel").also { currentTunnel = it }

                if (isConnected) {
                    backend.setState(tunnel, Tunnel.State.DOWN, null)
                    isConnected = false
                } else {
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
                    Toast.makeText(this@MainActivity, "خطأ في الاتصال: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                withContext(Dispatchers.Main) {
                    binding.btnConnect.isEnabled = true
                }
            }
        }
    }

    private fun updateConnectionUI(connected: Boolean) {
        if (connected) {
            binding.btnConnect.text = "متصل"
            binding.btnConnect.strokeColor = ColorStateList.valueOf(Color.parseColor("#10B981"))
            binding.btnConnect.setBackgroundColor(Color.parseColor("#064E3B"))
            binding.tvStatus.text = "اتصالك محمي ومشفّر عبر WireGuard"
            binding.tvStatus.setTextColor(Color.parseColor("#10B981"))
        } else {
            binding.btnConnect.text = "اتصال"
            binding.btnConnect.strokeColor = ColorStateList.valueOf(Color.parseColor("#FF6B00"))
            binding.btnConnect.setBackgroundColor(Color.parseColor("#1F242D"))
            binding.tvStatus.text = "غير متصل"
            binding.tvStatus.setTextColor(Color.parseColor("#9CA3AF"))
        }
    }

    private fun saveConfig(config: String) {
        getSharedPreferences("warp_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("wg_config", config)
            .apply()
    }

    private fun getSavedConfig(): String? {
        return getSharedPreferences("warp_prefs", Context.MODE_PRIVATE)
            .getString("wg_config", null)
    }

    private fun updateConfigUI() {
        val hasConfig = !getSavedConfig().isNullOrEmpty()
        if (hasConfig) {
            binding.tvConfigName.text = "ملف الإعدادات جاهز (WireGuard / WARP)"
            binding.tvConfigName.setTextColor(Color.parseColor("#10B981"))
        } else {
            binding.tvConfigName.text = "لا يوجد ملف إعدادات محمّل"
            binding.tvConfigName.setTextColor(Color.parseColor("#9CA3AF"))
        }
    }

    inner class WarpTunnel(private val tunnelName: String) : Tunnel {
        override fun getName(): String = tunnelName
        override fun onStateChange(newState: Tunnel.State) {}
    }
}
