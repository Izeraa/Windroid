package org.wayland.xdgbridge

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

class BridgeActivity : AppCompatActivity() {

    private enum class HomeTab {
        WINDOWS,
        LINUX,
        SYSTEM
    }

    companion object {
        private const val TERMUX_PACKAGE = "com.termux"
        private const val TERMUX_SERVICE = "com.termux.app.RunCommandService"
        private const val TERMUX_PERMISSION = "com.termux.permission.RUN_COMMAND"
        private const val REQUEST_TERMUX_PERMISSION = 9001
        private const val REQUEST_STORAGE_PERMISSION = 9002
        private const val REQUEST_NOTIFICATION_PERMISSION = 9003
    }

    private lateinit var waylandRootDir: File

    // Header / Sistema
    private lateinit var storagePathText: TextView
    private lateinit var btnGrantStorage: Button
    private lateinit var backgroundStatusText: TextView
    private lateinit var btnToggleWakeLock: Button
    private lateinit var btnBatteryExempt: Button

    // Abas
    private var activeTab: HomeTab = HomeTab.WINDOWS
    private lateinit var btnTabWindows: Button
    private lateinit var btnTabLinux: Button
    private lateinit var btnTabSystem: Button
    private lateinit var tabWindowsContainer: LinearLayout
    private lateinit var tabLinuxContainer: LinearLayout
    private lateinit var tabSystemContainer: LinearLayout

    // Aba Windows
    private lateinit var wineExeInput: EditText
    private lateinit var wineStatusText: TextView
    private lateinit var wineAppsListContainer: LinearLayout
    private var selectedWineRendererIndex = 0
    private var selectedWineResIndex = 0

    // Aba Linux
    private lateinit var linuxProgramInput: EditText
    private lateinit var linuxStatusText: TextView
    private lateinit var linuxAppsListContainer: LinearLayout
    private var selectedUbuntuGpuIndex = 0
    private var selectedLinuxAbiIndex = 0

    // GitHub Importer & Aplicativos Preparados (Linux)
    private lateinit var githubUrlInput: EditText
    private lateinit var appNameInput: EditText
    private lateinit var instructionsInput: EditText
    private lateinit var importStatusText: TextView
    private lateinit var importProgress: ProgressBar
    private lateinit var appsListContainer: LinearLayout

    // Aba Sistema & Termux
    private lateinit var termuxStatusText: TextView
    private lateinit var termuxCommandInput: EditText
    private lateinit var termuxOutputText: TextView
    private var pendingTermuxCmd: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        initStorageDirectories()
        BridgeSessionService.ensureRunning(this)
        requestBackgroundNotificationIfNeeded()

        setContentView(buildHomeUi())
        applyActiveTabUi()
        refreshStorageBanner()
        refreshBackgroundBanner()
        refreshWineExeList()
        refreshLinuxProgramsList()
        refreshAppsList()
        refreshTermuxStatus()
    }

    override fun onResume() {
        super.onResume()
        initStorageDirectories()
        BridgeSessionService.ensureRunning(this)
        if (::storagePathText.isInitialized) refreshStorageBanner()
        if (::backgroundStatusText.isInitialized) refreshBackgroundBanner()
        if (::wineAppsListContainer.isInitialized) refreshWineExeList()
        if (::linuxAppsListContainer.isInitialized) refreshLinuxProgramsList()
        if (::appsListContainer.isInitialized) refreshAppsList()
        if (::termuxStatusText.isInitialized) refreshTermuxStatus()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_TERMUX_PERMISSION) {
            refreshTermuxStatus()
            val cmd = pendingTermuxCmd
            pendingTermuxCmd = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (!cmd.isNullOrBlank()) {
                    dispatchTermuxRunCommand(cmd, "WineDroid")
                }
            } else if (!cmd.isNullOrBlank()) {
                showTermuxCommandFallbackDialog("Permissão RUN_COMMAND negada", cmd)
            }
        } else if (requestCode == REQUEST_STORAGE_PERMISSION) {
            initStorageDirectories()
            if (::storagePathText.isInitialized) refreshStorageBanner()
            if (::wineAppsListContainer.isInitialized) refreshWineExeList()
            if (::linuxAppsListContainer.isInitialized) refreshLinuxProgramsList()
            if (::appsListContainer.isInitialized) refreshAppsList()
        }
    }

    private fun hasSharedStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun resolveWaylandRootDir(): File {
        if (hasSharedStoragePermission()) {
            val extRoot = Environment.getExternalStorageDirectory()
            if (extRoot != null) {
                val candidate = File(extRoot, "WaylandDroid")
                if (candidate.exists() || candidate.mkdirs()) {
                    if (candidate.canWrite()) return candidate
                }
            }
        }
        val appExt = getExternalFilesDir(null)
        if (appExt != null) {
            val fallbackExt = File(appExt, "WaylandDroid")
            if (fallbackExt.exists() || fallbackExt.mkdirs()) {
                return fallbackExt
            }
        }
        return File(filesDir, "WaylandDroid").apply { mkdirs() }
    }

    private fun initStorageDirectories() {
        waylandRootDir = resolveWaylandRootDir()
        File(waylandRootDir, "wine-apps").mkdirs()
        File(waylandRootDir, "linux-apps").mkdirs()
        seedStarterAppsIfNeeded()
    }

    private fun refreshStorageBanner() {
        val usingSharedRoot = waylandRootDir.absolutePath.endsWith("/WaylandDroid") &&
            !waylandRootDir.absolutePath.contains("/Android/data/") &&
            !waylandRootDir.absolutePath.contains("/data/user/")
        if (usingSharedRoot) {
            storagePathText.text = "Pasta ativa: ${waylandRootDir.absolutePath}"
            btnGrantStorage.visibility = View.GONE
        } else {
            storagePathText.text =
                "Pasta temporária: ${waylandRootDir.absolutePath}\nLibere acesso para usar /storage/emulated/0/WaylandDroid"
            btnGrantStorage.visibility = View.VISIBLE
        }
    }

    private fun requestSharedStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (_: Exception) {
                    Toast.makeText(
                        this,
                        "Abra Configurações > Apps > WineDroid > Acesso a todos os arquivos.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ),
                REQUEST_STORAGE_PERMISSION
            )
        }
    }

    private fun requestBackgroundNotificationIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_NOTIFICATION_PERMISSION
                )
            }
        }
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(packageName)
        } catch (_: Exception) {
            false
        }
    }

    private fun requestIgnoreBatteryOptimization() {
        try {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Abra Configurações > Apps > WineDroid > Bateria > Sem restrições.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun refreshBackgroundBanner() {
        val daemon = if (BridgeSessionService.isServiceRunning) "2º Plano ATIVO" else "Iniciando 2º plano..."
        val wl = if (BridgeSessionService.isWakeLockHeld) "WakeLock ON" else "WakeLock OFF"
        val bat = if (isIgnoringBatteryOptimizations()) "Bateria: Sem restrições ✓" else "Bateria: Toque para liberar"
        backgroundStatusText.text = "$daemon · $wl · $bat\nMantém Wine, Box64 e PRoot Linux ativos ao alternar de janela"
        btnToggleWakeLock.text = if (BridgeSessionService.isWakeLockHeld) "WakeLock: ATIVO" else "Ativar WakeLock"
        btnBatteryExempt.visibility = if (isIgnoringBatteryOptimizations()) View.GONE else View.VISIBLE
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun cardDrawable(bgHex: String = "#1E293B", borderHex: String = "#334155"): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            setStroke(dp(1), Color.parseColor(borderHex))
            cornerRadius = dp(12).toFloat()
        }
    }

    private fun buttonDrawable(bgHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(8).toFloat()
        }
    }

    private fun styleInput(edit: EditText, hintText: String) {
        edit.hint = hintText
        edit.setHintTextColor(Color.parseColor("#64748B"))
        edit.setTextColor(Color.parseColor("#F8FAFC"))
        edit.textSize = 13f
        edit.setPadding(dp(12), dp(10), dp(12), dp(10))
        edit.background = cardDrawable("#0F172A", "#334155")
    }

    private fun makeDarkSpinnerAdapter(items: List<String>): ArrayAdapter<String> {
        return object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#F8FAFC"))
                view.textSize = 12f
                return view
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getDropDownView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#F8FAFC"))
                view.setBackgroundColor(Color.parseColor("#0F172A"))
                view.setPadding(dp(12), dp(10), dp(12), dp(10))
                view.textSize = 12f
                return view
            }
        }
    }

    private fun makeCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable()
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14)
            }
        }
    }

    private fun makeSectionTitle(title: String, subtitle: String? = null): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@BridgeActivity).apply {
                text = title
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
            })
            if (subtitle != null) {
                addView(TextView(this@BridgeActivity).apply {
                    text = subtitle
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 12f
                    setPadding(0, dp(2), 0, dp(10))
                })
            }
        }
    }

    private fun applyActiveTabUi() {
        tabWindowsContainer.visibility = if (activeTab == HomeTab.WINDOWS) View.VISIBLE else View.GONE
        tabLinuxContainer.visibility = if (activeTab == HomeTab.LINUX) View.VISIBLE else View.GONE
        tabSystemContainer.visibility = if (activeTab == HomeTab.SYSTEM) View.VISIBLE else View.GONE

        btnTabWindows.background = buttonDrawable(if (activeTab == HomeTab.WINDOWS) "#EA580C" else "#1E293B")
        btnTabWindows.setTextColor(Color.parseColor(if (activeTab == HomeTab.WINDOWS) "#FFFFFF" else "#CBD5E1"))

        btnTabLinux.background = buttonDrawable(if (activeTab == HomeTab.LINUX) "#2563EB" else "#1E293B")
        btnTabLinux.setTextColor(Color.parseColor(if (activeTab == HomeTab.LINUX) "#FFFFFF" else "#CBD5E1"))

        btnTabSystem.background = buttonDrawable(if (activeTab == HomeTab.SYSTEM) "#059669" else "#1E293B")
        btnTabSystem.setTextColor(Color.parseColor(if (activeTab == HomeTab.SYSTEM) "#FFFFFF" else "#CBD5E1"))
    }

    private fun buildHomeUi(): View {
        val scrollView = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }

        // Header
        root.addView(TextView(this).apply {
            text = "WineDroid"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Tradutor de Programas Windows (.exe) & Linux (Wayland / Box64)"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            setPadding(0, dp(2), 0, dp(12))
        })

        // Storage card (compacto)
        val storageCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable("#0F172A", "#334155")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        storagePathText = TextView(this).apply {
            text = "Pasta: ${waylandRootDir.absolutePath}"
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        storageCard.addView(storagePathText)
        btnGrantStorage = Button(this).apply {
            text = "Liberar Pasta /WaylandDroid na Raiz"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { topMargin = dp(8) }
            setOnClickListener { requestSharedStoragePermission() }
        }
        storageCard.addView(btnGrantStorage)
        root.addView(storageCard)

        // Background persistence card (compacto, focado em WakeLock e PRoot)
        val bgCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable("#0F172A", "#059669")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        backgroundStatusText = TextView(this).apply {
            text = "2º Plano ATIVO · WakeLock ON"
            setTextColor(Color.parseColor("#6EE7B7"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        bgCard.addView(backgroundStatusText)

        val bgRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        btnToggleWakeLock = Button(this).apply {
            text = "WakeLock: ATIVO"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#059669")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                BridgeSessionService.toggleWakeLock(this@BridgeActivity)
                backgroundStatusText.postDelayed({ refreshBackgroundBanner() }, 180)
            }
        }
        btnBatteryExempt = Button(this).apply {
            text = "Liberar Bateria"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#D97706")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { requestIgnoreBatteryOptimization() }
        }
        val btnCloseUbuntuTop = Button(this).apply {
            text = "Fechar Ubuntu"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#B91C1C")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
            setOnClickListener { closeUbuntuContainer() }
        }
        bgRow.addView(btnToggleWakeLock)
        bgRow.addView(btnBatteryExempt)
        bgRow.addView(btnCloseUbuntuTop)
        bgCard.addView(bgRow)
        root.addView(bgCard)

        // Tab Bar (Windows | Linux | Sistema)
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = cardDrawable("#0B1120", "#334155")
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        btnTabWindows = Button(this).apply {
            text = "Programas Windows"
            textSize = 12f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(4) }
            setOnClickListener {
                activeTab = HomeTab.WINDOWS
                applyActiveTabUi()
            }
        }
        btnTabLinux = Button(this).apply {
            text = "Programas Linux"
            textSize = 12f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(4) }
            setOnClickListener {
                activeTab = HomeTab.LINUX
                applyActiveTabUi()
            }
        }
        btnTabSystem = Button(this).apply {
            text = "Sistema"
            textSize = 12f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 0.72f)
            setOnClickListener {
                activeTab = HomeTab.SYSTEM
                applyActiveTabUi()
            }
        }
        tabBar.addView(btnTabWindows)
        tabBar.addView(btnTabLinux)
        tabBar.addView(btnTabSystem)
        root.addView(tabBar)

        // ============================================================
        // ABA 1: PROGRAMAS WINDOWS (Wine + Box64 + DXVK + .exe)
        // ============================================================
        tabWindowsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val wineCard = makeCard()
        wineCard.addView(
            makeSectionTitle(
                "Programas Windows (.exe / Wine + Box64 + DXVK)",
                "Coloque executáveis .exe/.msi em WaylandDroid/wine-apps/ ou rode winecfg e explorer no desktop virtual Wayland."
            )
        )

        val wineRenderers = UbuntuContainerManager.WineRenderer.values().toList()
        val wineRendererSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#EA580C")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        wineRendererSpinner.adapter = makeDarkSpinnerAdapter(
            wineRenderers.map { "Renderer DirectX: ${it.label}" }
        )
        wineRendererSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedWineRendererIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        wineCard.addView(wineRendererSpinner)

        val wineResOptions = listOf("1280x720", "1600x900", "1920x1080", "800x600")
        val wineResSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#334155")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        wineResSpinner.adapter = makeDarkSpinnerAdapter(
            wineResOptions.map { "Desktop Virtual Wine: $it" }
        )
        wineResSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedWineResIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        wineCard.addView(wineResSpinner)

        val wineTargetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        wineExeInput = EditText(this).apply {
            styleInput(this, "winecfg ou app.exe")
            setText("winecfg")
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val btnScanExe = Button(this).apply {
            text = "Detectar .exe"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40))
            setOnClickListener { pickDetectedWineExe() }
        }
        wineTargetRow.addView(wineExeInput)
        wineTargetRow.addView(btnScanExe)
        wineCard.addView(wineTargetRow)

        wineStatusText = TextView(this).apply {
            text = "WineApps: ${File(waylandRootDir, "wine-apps").absolutePath}"
            setTextColor(Color.parseColor("#FDBA74"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(8))
        }
        wineCard.addView(wineStatusText)

        wineCard.addView(Button(this).apply {
            text = "Executar .exe (Wine + Box64 + Wayland)"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            background = buttonDrawable("#EA580C")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { runWineExeViaTermux() }
        })

        val wineToolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        wineToolsRow.addView(Button(this).apply {
            text = "Instalar Wine + Box64 + DXVK"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#0F766E")
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { installWineBox64ViaTermux() }
        })
        wineToolsRow.addView(Button(this).apply {
            text = "Abrir Compositor"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener {
                openCompositorDirect("WineDroid Wayland", File(waylandRootDir, "wine-apps"))
            }
        })
        wineCard.addView(wineToolsRow)
        tabWindowsContainer.addView(wineCard)

        val wineListCard = makeCard()
        wineListCard.addView(
            makeSectionTitle(
                "Executáveis Windows em WaylandDroid/wine-apps/",
                "Lista automática de arquivos .exe e .msi prontos para iniciar."
            )
        )
        wineAppsListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wineListCard.addView(wineAppsListContainer)
        wineListCard.addView(Button(this).apply {
            text = "Atualizar Lista .exe"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { topMargin = dp(8) }
            setOnClickListener { refreshWineExeList() }
        })
        tabWindowsContainer.addView(wineListCard)
        root.addView(tabWindowsContainer)

        // ============================================================
        // ABA 2: PROGRAMAS LINUX (Tradutor ELF/Box64/Wayland + GitHub)
        // ============================================================
        tabLinuxContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val linuxRunnerCard = makeCard()
        linuxRunnerCard.addView(
            makeSectionTitle(
                "Programas Linux (Tradutor ARM64 / Box64 / Wayland)",
                "Traduza e execute binários Linux (ARM64 nativo ou x86_64 via Box64), .AppImage, .sh, .deb ou apps gráficos em WaylandDroid/linux-apps/."
            )
        )

        val gpuOptions = UbuntuContainerManager.GpuBackend.values().toList()
        val linuxGpuSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#2563EB")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        linuxGpuSpinner.adapter = makeDarkSpinnerAdapter(
            gpuOptions.map { "GPU Linux: ${it.label}" }
        )
        linuxGpuSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedUbuntuGpuIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        linuxRunnerCard.addView(linuxGpuSpinner)

        val abiOptions = UbuntuContainerManager.LinuxAbiMode.values().toList()
        val linuxAbiSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#334155")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        linuxAbiSpinner.adapter = makeDarkSpinnerAdapter(
            abiOptions.map { "Tradução ABI: ${it.label}" }
        )
        linuxAbiSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedLinuxAbiIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        linuxRunnerCard.addView(linuxAbiSpinner)

        val linuxTargetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        linuxProgramInput = EditText(this).apply {
            styleInput(this, "xterm, glxgears, app.AppImage ou binário")
            setText("xterm")
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val btnScanLinux = Button(this).apply {
            text = "Detectar Linux"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40))
            setOnClickListener { pickDetectedLinuxProgram() }
        }
        linuxTargetRow.addView(linuxProgramInput)
        linuxTargetRow.addView(btnScanLinux)
        linuxRunnerCard.addView(linuxTargetRow)

        linuxStatusText = TextView(this).apply {
            text = "LinuxApps: ${File(waylandRootDir, "linux-apps").absolutePath}"
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(8))
        }
        linuxRunnerCard.addView(linuxStatusText)

        linuxRunnerCard.addView(Button(this).apply {
            text = "Executar Programa Linux (PRoot + Wayland)"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { runLinuxProgramViaTermux() }
        })

        val linuxRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        linuxRow1.addView(Button(this).apply {
            text = "Instalar Tradutor Linux + Box64"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#0F766E")
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { installLinuxTranslatorViaTermux() }
        })
        linuxRow1.addView(Button(this).apply {
            text = "Terminal Tradutor aarch64"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#EA580C")
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener { openUbuntuContainer() }
        })
        linuxRunnerCard.addView(linuxRow1)

        linuxRunnerCard.addView(Button(this).apply {
            text = "Abrir Compositor Wayland (Mouse Azul)"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#1D4ED8")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(38)
            )
            setOnClickListener {
                openCompositorDirect("Linux Wayland", File(waylandRootDir, "linux-apps"))
            }
        })
        tabLinuxContainer.addView(linuxRunnerCard)

        // Lista de binários / pacotes Linux detectados
        val linuxDetectedCard = makeCard()
        linuxDetectedCard.addView(
            makeSectionTitle(
                "Programas Linux em WaylandDroid/linux-apps/",
                "Detecta binários ELF (ARM64 / x86_64 Box64), .AppImage, .sh e .deb."
            )
        )
        linuxAppsListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        linuxDetectedCard.addView(linuxAppsListContainer)
        linuxDetectedCard.addView(Button(this).apply {
            text = "Atualizar Lista Linux"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { topMargin = dp(8) }
            setOnClickListener { refreshLinuxProgramsList() }
        })
        tabLinuxContainer.addView(linuxDetectedCard)

        // Baixar projeto Linux do GitHub
        val githubCard = makeCard()
        githubCard.addView(
            makeSectionTitle(
                "Baixar Programa Linux do GitHub",
                "Baixa o código-fonte para WaylandDroid/nome_do_app e prepara as instruções de tradução ARM64/Wayland."
            )
        )
        githubUrlInput = EditText(this).apply {
            styleInput(this, "https://github.com/usuario/projeto ou usuario/projeto")
        }
        githubCard.addView(githubUrlInput)

        appNameInput = EditText(this).apply {
            styleInput(this, "Nome do aplicativo (opcional)")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        githubCard.addView(appNameInput)

        instructionsInput = EditText(this).apply {
            styleInput(this, "Instruções de tradução para Android/Wayland")
            setText("Mapear janelas para wl_surface + xdg_toplevel e compilar ARM64 / Box64.")
            minLines = 2
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        githubCard.addView(instructionsInput)

        importProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        githubCard.addView(importProgress)

        importStatusText = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 12f
            setPadding(0, dp(6), 0, dp(8))
        }
        githubCard.addView(importStatusText)

        githubCard.addView(Button(this).apply {
            text = "Baixar e Preparar Programa Linux"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            )
            setOnClickListener { startGithubDownload() }
        })
        tabLinuxContainer.addView(githubCard)

        // Aplicativos Linux preparados
        val appsHeaderCard = makeCard()
        appsHeaderCard.addView(
            makeSectionTitle(
                "Aplicativos Preparados (WaylandDroid/)",
                "Projetos baixados ou prontos para abrir no Compositor Wayland."
            )
        )
        appsListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appsHeaderCard.addView(appsListContainer)
        tabLinuxContainer.addView(appsHeaderCard)

        root.addView(tabLinuxContainer)

        // ============================================================
        // ABA 3: SISTEMA & TERMUX
        // ============================================================
        tabSystemContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val termuxCard = makeCard()
        termuxCard.addView(
            makeSectionTitle(
                "Termux (GPLv3) & Container Ubuntu 24.04",
                "Executa Wine, Box64 e programas Linux no container PRoot via Termux RUN_COMMAND."
            )
        )

        termuxStatusText = TextView(this).apply {
            text = "Verificando Termux (com.termux)..."
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
            setPadding(0, 0, 0, dp(10))
        }
        termuxCard.addView(termuxStatusText)

        termuxCard.addView(Button(this).apply {
            text = "Abrir Container Ubuntu + Tradutor aarch64"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            background = buttonDrawable("#EA580C")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { openUbuntuContainer() }
        })

        termuxCard.addView(Button(this).apply {
            text = "Instalar Base PRoot + Clang/GCC + X11 (Termux)"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#0F766E")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { installTermuxBaseTools() }
        })

        val termuxRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        termuxRow.addView(Button(this).apply {
            text = "Abrir / Liberar Termux"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { openOrUnlockTermux() }
        })
        termuxRow.addView(Button(this).apply {
            text = "GitHub Termux (GPLv3)"
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#1E293B")
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
            setOnClickListener {
                launchBrowserIntent("https://github.com/termux/termux-app/releases")
            }
        })
        termuxCard.addView(termuxRow)

        termuxCard.addView(Button(this).apply {
            text = "Parar Sessão em 2º Plano"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#475569")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(38)
            )
            setOnClickListener {
                BridgeSessionService.exitBackgroundSession(this@BridgeActivity)
                Toast.makeText(this@BridgeActivity, "Sessão em segundo plano encerrada.", Toast.LENGTH_SHORT).show()
                backgroundStatusText.postDelayed({ refreshBackgroundBanner() }, 200)
            }
        })
        tabSystemContainer.addView(termuxCard)

        val localShellCard = makeCard()
        localShellCard.addView(
            makeSectionTitle(
                "Shell Local (WaylandDroid/)",
                "Inspecione arquivos em wine-apps/, linux-apps/ e execute comandos rápidos Android."
            )
        )
        termuxCommandInput = EditText(this).apply {
            styleInput(this, "Comando shell (ex: ls -la linux-apps wine-apps)")
            setText("ls -la linux-apps wine-apps")
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        localShellCard.addView(termuxCommandInput)

        localShellCard.addView(Button(this).apply {
            text = "Executar no Shell Local"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { runLocalShellCommand() }
        })

        termuxOutputText = TextView(this).apply {
            text = "Saída do terminal integrado aparecerá aqui."
            setTextColor(Color.parseColor("#6EE7B7"))
            setBackgroundColor(Color.parseColor("#020617"))
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        localShellCard.addView(termuxOutputText)
        tabSystemContainer.addView(localShellCard)

        root.addView(tabSystemContainer)

        scrollView.addView(root)
        return scrollView
    }

    // ============================================================
    // ABA WINDOWS: DETECÇÃO E EXECUÇÃO (.exe / Wine + Box64)
    // ============================================================

    private fun refreshWineExeList() {
        if (!::wineAppsListContainer.isInitialized) return
        wineAppsListContainer.removeAllViews()
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val exes = mgr.scanWineExecutables()

        if (exes.isEmpty()) {
            wineAppsListContainer.addView(TextView(this).apply {
                text = "Nenhum .exe/.msi encontrado em WaylandDroid/wine-apps/ ainda.\nCopie arquivos para lá ou use 'winecfg' / 'explorer' acima."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(10), dp(12), dp(10))
            })
            return
        }

        for (file in exes) {
            val kb = max(1L, file.length() / 1024L)
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            infoCol.addView(TextView(this).apply {
                text = file.name
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
            })
            infoCol.addView(TextView(this).apply {
                text = "Windows PE · ${kb} KB"
                setTextColor(Color.parseColor("#FDBA74"))
                textSize = 11f
            })
            box.addView(infoCol)
            box.addView(Button(this).apply {
                text = "Executar"
                setTextColor(Color.WHITE)
                textSize = 11f
                isAllCaps = false
                background = buttonDrawable("#EA580C")
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
                setOnClickListener {
                    wineExeInput.setText(file.name)
                    runWineExeViaTermux()
                }
            })
            wineAppsListContainer.addView(box)
        }
    }

    private fun pickDetectedWineExe() {
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val exes = mgr.scanWineExecutables()
        if (exes.isEmpty()) {
            val builtins = arrayOf("winecfg", "explorer", "notepad.exe", "taskmgr.exe", "cmd.exe")
            AlertDialog.Builder(this)
                .setTitle("Nenhum .exe encontrado")
                .setMessage(
                    "Coloque arquivos .exe ou .msi em:\n${mgr.wineAppsDir.absolutePath}\n\n" +
                        "Ou escolha um utilitário padrão do Wine:"
                )
                .setItems(builtins) { _, idx ->
                    wineExeInput.setText(builtins[idx])
                    wineStatusText.text = "Alvo selecionado: ${builtins[idx]}"
                }
                .setNegativeButton("Fechar", null)
                .show()
            return
        }

        val labels = exes.map { "${it.name} (${max(1L, it.length() / 1024L)} KB)" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Executáveis Windows (.exe / .msi)")
            .setItems(labels) { _, which ->
                val chosen = exes[which]
                wineExeInput.setText(chosen.name)
                wineStatusText.text = "Selecionado: ${chosen.name}"
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun runWineExeViaTermux() {
        val target = wineExeInput.text.toString().trim().ifEmpty { "winecfg" }
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val renderer = UbuntuContainerManager.WineRenderer.values().getOrNull(selectedWineRendererIndex)
            ?: UbuntuContainerManager.WineRenderer.DXVK_VULKAN
        val resList = listOf("1280x720", "1600x900", "1920x1080", "800x600")
        val desktopRes = resList.getOrElse(selectedWineResIndex) { "1280x720" }

        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val script = mgr.buildProotRunWineExeScript(target, gpu, renderer, desktopRes)
        copyCommandToClipboard("winedroid_run", script)
        wineStatusText.text = "Executando $target (${renderer.id} · $desktopRes)..."
        sendScriptToTermuxOrOpen(
            script = script,
            toastMsg = "Executando $target no Wine + Box64!",
            fallbackTitle = "Executar Windows (.exe) no Termux"
        ) {
            openCompositorDirect(target, mgr.wineAppsDir)
        }
    }

    private fun installWineBox64ViaTermux() {
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val renderer = UbuntuContainerManager.WineRenderer.values().getOrNull(selectedWineRendererIndex)
            ?: UbuntuContainerManager.WineRenderer.DXVK_VULKAN
        val script = UbuntuContainerManager(this, waylandRootDir).buildProotInstallWineBox64Script(gpu, renderer)
        copyCommandToClipboard("winedroid_install_wine", script)
        wineStatusText.text = "Instalando Wine + Box64 + DXVK no container Ubuntu ARM64..."
        sendScriptToTermuxOrOpen(
            script = script,
            toastMsg = "Instalando Wine + Box64 + DXVK via Termux!",
            fallbackTitle = "Instalar Wine + Box64 + DXVK"
        )
    }

    // ============================================================
    // ABA LINUX: TRADUTOR DE PROGRAMAS LINUX & GITHUB
    // ============================================================

    private fun refreshLinuxProgramsList() {
        if (!::linuxAppsListContainer.isInitialized) return
        linuxAppsListContainer.removeAllViews()
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val progs = mgr.scanLinuxPrograms()

        if (progs.isEmpty()) {
            linuxAppsListContainer.addView(TextView(this).apply {
                text = "Nenhum programa Linux em WaylandDroid/linux-apps/ ainda.\nCopie binários ELF, .AppImage, .sh ou .deb para lá, ou rode xterm / glxgears acima."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(10), dp(12), dp(10))
            })
            return
        }

        for (file in progs) {
            val kb = max(1L, file.length() / 1024L)
            val archInfo = mgr.inspectElfArch(file)
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            infoCol.addView(TextView(this).apply {
                text = file.name
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
            })
            infoCol.addView(TextView(this).apply {
                text = "$archInfo · ${kb} KB"
                setTextColor(Color.parseColor("#93C5FD"))
                textSize = 11f
            })
            box.addView(infoCol)
            box.addView(Button(this).apply {
                text = "Executar"
                setTextColor(Color.WHITE)
                textSize = 11f
                isAllCaps = false
                background = buttonDrawable("#2563EB")
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
                setOnClickListener {
                    linuxProgramInput.setText(file.name)
                    runLinuxProgramViaTermux()
                }
            })
            linuxAppsListContainer.addView(box)
        }
    }

    private fun pickDetectedLinuxProgram() {
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val progs = mgr.scanLinuxPrograms()
        if (progs.isEmpty()) {
            val builtins = arrayOf("xterm", "glxgears", "xclock", "xeyes", "uname -a && lscpu")
            AlertDialog.Builder(this)
                .setTitle("Nenhum binário em linux-apps/")
                .setMessage(
                    "Coloque binários Linux (ARM64 ou x86_64), .AppImage, .sh ou .deb em:\n${mgr.linuxAppsDir.absolutePath}\n\n" +
                        "Ou escolha um programa Linux padrão para testar:"
                )
                .setItems(builtins) { _, idx ->
                    linuxProgramInput.setText(builtins[idx])
                    linuxStatusText.text = "Alvo Linux selecionado: ${builtins[idx]}"
                }
                .setNegativeButton("Fechar", null)
                .show()
            return
        }

        val labels = progs.map { "${it.name} (${mgr.inspectElfArch(it)})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Programas Linux Detectados")
            .setItems(labels) { _, which ->
                val chosen = progs[which]
                linuxProgramInput.setText(chosen.name)
                linuxStatusText.text = "Selecionado: ${chosen.name} (${mgr.inspectElfArch(chosen)})"
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun runLinuxProgramViaTermux() {
        val target = linuxProgramInput.text.toString().trim().ifEmpty { "xterm" }
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val abi = UbuntuContainerManager.LinuxAbiMode.values().getOrNull(selectedLinuxAbiIndex)
            ?: UbuntuContainerManager.LinuxAbiMode.AUTO
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val script = mgr.buildProotRunLinuxProgramScript(target, gpu, abi)
        copyCommandToClipboard("winedroid_linux_run", script)
        linuxStatusText.text = "Executando $target (${abi.id} · ${gpu.id})..."
        sendScriptToTermuxOrOpen(
            script = script,
            toastMsg = "Executando programa Linux ($target) no container!",
            fallbackTitle = "Executar Programa Linux no Termux"
        ) {
            openUbuntuContainer()
        }
    }

    private fun installLinuxTranslatorViaTermux() {
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val script = UbuntuContainerManager(this, waylandRootDir).buildProotInstallLinuxTranslatorScript(gpu)
        copyCommandToClipboard("winedroid_install_linux", script)
        linuxStatusText.text = "Instalando Tradutor Linux (Box64 + Wayland + Xwayland + GCC/G++)..."
        sendScriptToTermuxOrOpen(
            script = script,
            toastMsg = "Instalando Tradutor Linux + Box64 + GUI no Ubuntu!",
            fallbackTitle = "Instalar Tradutor Linux + Box64"
        )
    }

    private fun openUbuntuContainer() {
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val intent = Intent(this, UbuntuShellActivity::class.java).apply {
            putExtra("GPU_BACKEND", gpu.id)
        }
        startActivity(intent)
    }

    private fun openCompositorDirect(label: String, dir: File) {
        val intent = Intent(this, CompositorActivity::class.java).apply {
            putExtra("APP_NAME", label)
            putExtra("APP_DIR", dir.apply { mkdirs() }.absolutePath)
        }
        startActivity(intent)
    }

    // ============================================================
    // GITHUB IMPORTER & APLICATIVOS PREPARADOS
    // ============================================================

    private fun parseGithubOwnerRepo(raw: String): Pair<String, String>? {
        val cleaned = raw.trim().removeSuffix("/").removeSuffix(".git")
        val shortMatch = Regex("^([a-zA-Z0-9_.-]+)/([a-zA-Z0-9_.-]+)$").find(cleaned)
        if (shortMatch != null) {
            return shortMatch.groupValues[1] to shortMatch.groupValues[2]
        }
        return try {
            val u = URL(cleaned)
            if (u.protocol != "https" || u.host.lowercase() != "github.com") return null
            val parts = u.path.split("/").filter { it.isNotEmpty() }
            if (parts.size < 2) null else parts[0] to parts[1]
        } catch (_: Exception) {
            null
        }
    }

    private fun startGithubDownload() {
        val parsed = parseGithubOwnerRepo(githubUrlInput.text.toString())
        if (parsed == null) {
            importStatusText.text = "Informe um link válido do GitHub (ex: https://github.com/dono/repo)."
            return
        }
        val (owner, repo) = parsed
        val rawName = appNameInput.text.toString().trim().ifEmpty { repo }
        val safeApp = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val appDir = File(waylandRootDir, safeApp)
        val srcDir = File(appDir, "src").apply { mkdirs() }
        val instructions = instructionsInput.text.toString().trim()

        importProgress.visibility = View.VISIBLE
        importProgress.isIndeterminate = false
        importProgress.progress = 15
        importStatusText.text = "Baixando repositório $owner/$repo..."

        Thread {
            try {
                val repoConn = (URL("https://api.github.com/repos/$owner/$repo").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "WineDroid-APK")
                }
                if (repoConn.responseCode !in 200..299) {
                    throw Exception("Repositório não encontrado (HTTP ${repoConn.responseCode})")
                }
                val repoJson = JSONObject(repoConn.inputStream.bufferedReader().readText())
                val branch = repoJson.optString("default_branch", "main")

                val treeConn = (URL("https://api.github.com/repos/$owner/$repo/git/trees/$branch?recursive=1").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "WineDroid-APK")
                }
                if (treeConn.responseCode !in 200..299) {
                    throw Exception("Erro ao listar arquivos (HTTP ${treeConn.responseCode})")
                }
                val treeJson = JSONObject(treeConn.inputStream.bufferedReader().readText())
                val treeArr = treeJson.optJSONArray("tree") ?: throw Exception("Árvore vazia")

                val allowedExts = setOf(".c", ".h", ".cpp", ".hpp", ".rs", ".py", ".sh", ".md", ".txt", ".cmake", ".mk", ".json", ".kt", ".xml")
                val targets = mutableListOf<String>()
                for (i in 0 until treeArr.length()) {
                    val item = treeArr.getJSONObject(i)
                    if (item.optString("type") != "blob") continue
                    if (item.optLong("size", 0L) > 180_000L) continue
                    val p = item.optString("path")
                    val name = File(p).name
                    if (allowedExts.any { p.endsWith(it, true) } || name == "Makefile" || name == "CMakeLists.txt") {
                        targets.add(p)
                    }
                    if (targets.size >= 24) break
                }

                runOnUiThread {
                    importProgress.progress = 55
                    importStatusText.text = "Baixando ${targets.size} arquivos para WaylandDroid/$safeApp..."
                }

                var savedCount = 0
                for (relPath in targets) {
                    val outFile = File(srcDir, relPath)
                    if (!outFile.canonicalPath.startsWith(srcDir.canonicalPath + File.separator)) continue
                    outFile.parentFile?.mkdirs()
                    val rawUrl = "https://raw.githubusercontent.com/$owner/$repo/$branch/$relPath"
                    try {
                        val fConn = URL(rawUrl).openConnection() as HttpURLConnection
                        if (fConn.responseCode in 200..299) {
                            fConn.inputStream.use { inp ->
                                FileOutputStream(outFile).use { out -> inp.copyTo(out) }
                            }
                            savedCount++
                        }
                    } catch (_: Exception) {}
                }

                val prompt = buildString {
                    appendLine("WINEDROID LINUX TRANSLATOR")
                    appendLine("PASTA: WaylandDroid/$safeApp")
                    appendLine("ORIGEM: https://github.com/$owner/$repo")
                    appendLine("INSTRUÇÕES: $instructions")
                    appendLine("ARQUIVOS:")
                    targets.forEach { appendLine("- src/$it") }
                }
                File(appDir, "brain_prompt.txt").writeText(prompt)
                File(appDir, "bridge.meta.json").writeText(
                    JSONObject().apply {
                        put("name", safeApp)
                        put("github", "$owner/$repo")
                        put("instructions", instructions)
                    }.toString(2)
                )

                runOnUiThread {
                    importProgress.progress = 100
                    importProgress.visibility = View.GONE
                    importStatusText.text = "Pronto! $savedCount arquivos salvos em WaylandDroid/$safeApp"
                    githubUrlInput.setText("")
                    appNameInput.setText("")
                    refreshAppsList()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    importProgress.visibility = View.GONE
                    importStatusText.text = "Erro: ${e.message}"
                }
            }
        }.start()
    }

    private fun seedStarterAppsIfNeeded() {
        val reserved = setOf("wine-apps", "linux-apps")
        val existing = waylandRootDir.listFiles()?.filter {
            it.isDirectory && !it.name.startsWith(".") && !reserved.contains(it.name)
        } ?: emptyList()
        if (existing.isNotEmpty()) return

        val demo1 = File(waylandRootDir, "compositor-c11-demo")
        File(demo1, "src").mkdirs()
        File(demo1, "src/main.c").writeText("#include <wayland-server.h>\nint main(void) { return 0; }\n")
        File(demo1, "brain_prompt.txt").writeText("Mapear janela principal para wl_surface + xdg_toplevel maximizada.")

        val demo2 = File(waylandRootDir, "editor-vetorial-arm64")
        File(demo2, "src").mkdirs()
        File(demo2, "src/canvas_shm.c").writeText("#include <stdint.h>\n// Canvas 2D ARM64 via wl_shm\n")
        File(demo2, "brain_prompt.txt").writeText("Ativar lupa de precisão e arrasto travado para edição vetorial.")
    }

    private fun refreshAppsList() {
        if (!::appsListContainer.isInitialized) return
        appsListContainer.removeAllViews()
        val reserved = setOf("wine-apps", "linux-apps")
        val appDirs = waylandRootDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") && !reserved.contains(it.name) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

        if (appDirs.isEmpty()) {
            appsListContainer.addView(TextView(this).apply {
                text = "Nenhum programa preparado ainda."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 13f
            })
            return
        }

        for (dir in appDirs) {
            val fileCount = dir.walkTopDown().count { it.isFile }
            val itemBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }

            itemBox.addView(TextView(this).apply {
                text = dir.name
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
            })
            itemBox.addView(TextView(this).apply {
                text = "WaylandDroid/${dir.name} · $fileCount arquivo(s)"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                setPadding(0, dp(2), 0, dp(10))
            })

            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(Button(this).apply {
                text = "Abrir Compositor"
                setTextColor(Color.WHITE)
                textSize = 12f
                isAllCaps = false
                background = buttonDrawable("#2563EB")
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) }
                setOnClickListener { openCompositorDirect(dir.name, dir) }
            })
            row.addView(Button(this).apply {
                text = "Ver Pasta / Plano"
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 12f
                isAllCaps = false
                background = buttonDrawable("#334155")
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                setOnClickListener { showAppFolderDialog(dir) }
            })
            itemBox.addView(row)
            appsListContainer.addView(itemBox)
        }
    }

    private fun showAppFolderDialog(appDir: File) {
        val files = appDir.walkTopDown().filter { it.isFile }.map {
            it.relativeTo(appDir).path
        }.take(25).toList()

        val promptFile = File(appDir, "brain_prompt.txt")
        val promptContent = if (promptFile.exists()) promptFile.readText() else "(Sem instruções salvas)"

        val message = buildString {
            appendLine("Pasta: WaylandDroid/${appDir.name}")
            appendLine()
            appendLine("Arquivos (${files.size}):")
            files.forEach { appendLine("• $it") }
            appendLine()
            appendLine("Plano de Tradução:")
            appendLine(promptContent)
        }

        AlertDialog.Builder(this)
            .setTitle(appDir.name)
            .setMessage(message)
            .setPositiveButton("Copiar Plano") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("winedroid_plan", promptContent))
                Toast.makeText(this, "Plano copiado!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ============================================================
    // ABA SISTEMA & TERMUX
    // ============================================================

    private fun isTermuxInstalled(): Boolean {
        return try {
            packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun refreshTermuxStatus() {
        val installed = isTermuxInstalled()
        val hasPerm = ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        termuxStatusText.text = when {
            !installed -> "Termux (com.termux) não encontrado. Instale pelo GitHub oficial (GPLv3) ou use o Tradutor Ubuntu interno."
            hasPerm -> "Termux detectado · Permissão RUN_COMMAND ativa! Pronto para Wine + Box64 + Linux PRoot."
            else -> "Termux detectado · Se o Android negar RUN_COMMAND, use 'Abrir / Liberar Termux' para colar o script."
        }
    }

    private fun buildTermuxUnlockPrefix(): String {
        return "mkdir -p ~/.termux && (grep -q 'allow-external-apps=true' ~/.termux/termux.properties 2>/dev/null || (echo 'allow-external-apps=true' >> ~/.termux/termux.properties && (termux-reload-settings >/dev/null 2>&1 || true)))"
    }

    private fun copyCommandToClipboard(label: String, commandText: String) {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, commandText))
        }
    }

    private fun launchBrowserIntent(urlStr: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urlStr)))
        } catch (_: Exception) {
            Toast.makeText(this, "Nenhum navegador encontrado no aparelho.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAppPermissionsSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Abra Configurações > Apps > WineDroid > Permissões.", Toast.LENGTH_LONG).show()
        }
    }

    private fun sendScriptToTermuxOrOpen(
        script: String,
        toastMsg: String,
        fallbackTitle: String,
        onNoTermux: (() -> Unit)? = null
    ) {
        if (!isTermuxInstalled()) {
            if (onNoTermux != null) {
                onNoTermux()
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Termux não instalado")
                    .setMessage(
                        "O Termux (GPLv3 · github.com/termux) não está instalado neste aparelho.\n\n" +
                            "O comando já foi copiado. Instale o Termux pelo GitHub ou abra o Terminal Tradutor interno."
                    )
                    .setPositiveButton("Baixar Termux (GitHub)") { _, _ ->
                        launchBrowserIntent("https://github.com/termux/termux-app/releases")
                    }
                    .setNeutralButton("Terminal Ubuntu") { _, _ ->
                        openUbuntuContainer()
                    }
                    .setNegativeButton("Fechar", null)
                    .show()
            }
            return
        }

        if (ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            pendingTermuxCmd = script
            ActivityCompat.requestPermissions(this, arrayOf(TERMUX_PERMISSION), REQUEST_TERMUX_PERMISSION)
            return
        }
        dispatchTermuxRunCommand(script, toastMsg, fallbackTitle)
    }

    private fun dispatchTermuxRunCommand(
        scriptText: String,
        toastMsg: String = "Comando enviado ao Termux!",
        fallbackTitle: String = "Executar no Termux"
    ) {
        copyCommandToClipboard("winedroid_termux_cmd", scriptText)
        try {
            val intent = Intent("com.termux.RUN_COMMAND").apply {
                setClassName(TERMUX_PACKAGE, TERMUX_SERVICE)
                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", scriptText))
                putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            if (::termuxOutputText.isInitialized) {
                termuxOutputText.text = "Comando enviado ao Termux (RUN_COMMAND)!"
            }
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
        } catch (se: SecurityException) {
            showTermuxCommandFallbackDialog(
                "O Termux exige 'allow-external-apps=true' em ~/.termux/termux.properties ou permissão RUN_COMMAND.",
                scriptText,
                fallbackTitle
            )
        } catch (e: Exception) {
            showTermuxCommandFallbackDialog(e.message ?: "Erro ao abrir Termux", scriptText, fallbackTitle)
        }
    }

    private fun showTermuxCommandFallbackDialog(
        reason: String,
        scriptText: String,
        title: String = "Executar no Termux"
    ) {
        copyCommandToClipboard("winedroid_termux_cmd", scriptText)
        if (::termuxOutputText.isInitialized) {
            termuxOutputText.text = "$reason\nComando copiado para a área de transferência."
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(
                "$reason\n\n" +
                    "O script completo já foi COPIADO. Toque em 'Abrir Termux e Colar' ou libere a permissão do app."
            )
            .setPositiveButton("Abrir Termux e Colar") { _, _ ->
                copyCommandToClipboard("winedroid_termux_cmd", scriptText)
                packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
                Toast.makeText(this, "Cole no Termux e pressione Enter!", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Permissões") { _, _ ->
                openAppPermissionsSettings()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun installTermuxBaseTools() {
        val unlockPrefix = buildTermuxUnlockPrefix()
        val installCmd =
            "$unlockPrefix; pkg update -y && pkg install -y proot x11-repo clang make cmake pkg-config git curl wget unzip xz-utils; echo 'Base Termux PRoot + X11 + Clang pronta!'"
        copyCommandToClipboard("winedroid_termux_base", installCmd)
        sendScriptToTermuxOrOpen(
            script = installCmd,
            toastMsg = "Instalando PRoot + X11 + Clang no Termux!",
            fallbackTitle = "Instalar Base Termux"
        )
    }

    private fun openOrUnlockTermux() {
        val unlockCmd = buildTermuxUnlockPrefix()
        copyCommandToClipboard("winedroid_termux_unlock", unlockCmd)
        val launch = packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)
        if (launch != null) {
            startActivity(launch)
            Toast.makeText(this, "Comando allow-external-apps copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
        } else {
            launchBrowserIntent("https://github.com/termux/termux-app/releases")
        }
    }

    private fun closeUbuntuContainer() {
        UbuntuShellActivity.closeIfOpen()
        BridgeSessionService.stopServerOnly(this)
        runCatching {
            ProcessBuilder("sh", "-c", "pkill -9 -f 'proot|ubuntu-rootfs|ubuntu-arm64|wine|box64' 2>/dev/null || true").start()
        }
        val killUbuntuCmd = "pkill -9 -f 'proot|ubuntu-rootfs|ubuntu-arm64|wine|box64' || pkill -f proot || true; echo 'Container Ubuntu encerrado.'"
        val hasPerm = isTermuxInstalled() &&
            ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            runCatching {
                val intent = Intent("com.termux.RUN_COMMAND").apply {
                    setClassName(TERMUX_PACKAGE, TERMUX_SERVICE)
                    putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                    putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", killUbuntuCmd))
                    putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                    putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                    putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            }
        }
        if (::termuxOutputText.isInitialized) {
            termuxOutputText.text = "Container Ubuntu / PRoot encerrado."
        }
        Toast.makeText(this, "Container Ubuntu fechado!", Toast.LENGTH_SHORT).show()
        refreshBackgroundBanner()
    }

    private fun runLocalShellCommand() {
        val cmd = termuxCommandInput.text.toString().trim()
        if (cmd.isEmpty()) return
        termuxOutputText.text = "$ $cmd\nExecutando..."
        Thread {
            try {
                val proc = ProcessBuilder("sh", "-c", cmd)
                    .directory(waylandRootDir)
                    .redirectErrorStream(true)
                    .start()
                val out = proc.inputStream.bufferedReader().readText()
                val exit = proc.waitFor()
                runOnUiThread {
                    termuxOutputText.text = "$ $cmd (exit $exit)\n" + out.ifBlank { "(sem saída)" }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    termuxOutputText.text = "Erro shell: ${e.message}"
                }
            }
        }.start()
    }
}
