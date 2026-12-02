package org.wayland.xdgbridge

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.Process
import android.system.Os
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.util.zip.GZIPInputStream

class UbuntuContainerManager(
    private val context: Context,
    private val waylandRootDir: File
) {
    enum class GpuBackend(val id: String, val label: String) {
        OPENGL_VULKAN_HYBRID("opengl_vulkan_hybrid", "Híbrido: OpenGL ES 3.2 + Vulkan (Zink/EGL)"),
        VULKAN("vulkan", "Vulkan Hardware (Adreno/Mali ICD + Zink)"),
        OPENGL_ES("opengl_es", "OpenGL ES 3.2 (EGL / VirGL Wayland)"),
        SOFTWARE_CPU("software_cpu", "Software CPU (Mesa llvmpipe)");

        companion object {
            fun fromId(raw: String?): GpuBackend {
                return values().firstOrNull { it.id == raw } ?: OPENGL_VULKAN_HYBRID
            }
        }
    }

    enum class RuntimeLayer(val id: String, val label: String) {
        AUTO("auto", "Auto (ART/JVM + NDK + Ubuntu aarch64)"),
        ART_JVM("art_jvm", "ART / JVM (Kotlin Framework + JNI)"),
        NDK_BIONIC("ndk_bionic", "NDK Nativo (aarch64-linux-android / Bionic)"),
        UBUNTU_GLIBC("ubuntu_glibc", "Ubuntu aarch64 RootFS (glibc PRoot)");

        companion object {
            fun fromId(raw: String?): RuntimeLayer {
                return values().firstOrNull { it.id == raw } ?: AUTO
            }
        }
    }

    enum class WineRenderer(val id: String, val label: String) {
        DXVK_VULKAN("dxvk_vulkan", "DXVK (DirectX 9/10/11 -> Vulkan)"),
        WINED3D_ZINK("wined3d_zink", "WineD3D OpenGL -> Zink Vulkan"),
        VIRGL_OPENGL("virgl_opengl", "WineD3D -> VirGL OpenGL ES 3.2"),
        SOFTWARE_GDI("software_gdi", "Software / Wine GDI (llvmpipe)");

        companion object {
            fun fromId(raw: String?): WineRenderer {
                return values().firstOrNull { it.id == raw } ?: DXVK_VULKAN
            }
        }
    }

    enum class LinuxAbiMode(val id: String, val label: String) {
        AUTO("auto", "Auto (ELF ARM64 nativo vs x86_64 Box64)"),
        ARM64_NATIVE("arm64", "ARM64 Nativo (aarch64 PRoot glibc)"),
        X86_64_BOX64("box64", "x86_64 -> Box64 Dynarec (Linux x64)"),
        WAYLAND_X11("xwayland", "GUI Wayland / Xwayland (:0 -> wayland-0)");

        companion object {
            fun fromId(raw: String?): LinuxAbiMode {
                return values().firstOrNull { it.id == raw } ?: AUTO
            }
        }
    }

    data class Aarch64HardwareReport(
        val machineArch: String,
        val abis: String,
        val is64Bit: Boolean,
        val cpuCores: Int,
        val artVmName: String,
        val artVmVersion: String,
        val ndkLinker64Present: Boolean,
        val vulkanLibPresent: Boolean,
        val vulkanLevel: Int,
        val vulkanVersion: String,
        val glVendor: String,
        val glRenderer: String,
        val glVersion: String
    ) {
        fun shortBadge(): String {
            val vkBadge = if (vulkanVersion != "indisponível") "Vulkan $vulkanVersion" else "Vulkan N/D"
            return "$machineArch · $cpuCores cores · GL: $glRenderer · $vkBadge"
        }
    }

    data class LlamafileEndpointDetection(
        val lanIps: List<String>,
        val primaryLanIp: String?,
        val activePort: Int?,
        val listeningPorts: List<Int>,
        val lanReachable: Boolean,
        val source: String,
        val summaryUrl: String
    )

    companion object {
        const val UBUNTU_BASE_ARM64_URL =
            "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.1-base-arm64.tar.gz"
    }

    // Armazenado no ext4/f2fs interno do app para suportar symlinks POSIX e chmod +x reais
    val rootfsDir: File = File(context.filesDir, "ubuntu-rootfs").apply { mkdirs() }
    val containerMetaDir: File = File(waylandRootDir, ".ubuntu-container").apply { mkdirs() }
    val wineAppsDir: File = File(waylandRootDir, "wine-apps").apply { mkdirs() }
    val linuxAppsDir: File = File(waylandRootDir, "linux-apps").apply { mkdirs() }

    fun scanWineExecutables(): List<File> {
        val found = mutableListOf<File>()
        val roots = listOf(wineAppsDir, waylandRootDir)
        for (r in roots) {
            r.walkTopDown().maxDepth(3).filter {
                it.isFile && (it.name.endsWith(".exe", true) || it.name.endsWith(".msi", true))
            }.forEach { file ->
                if (found.none { it.absolutePath == file.absolutePath }) {
                    found.add(file)
                }
            }
        }
        return found.sortedBy { it.name.lowercase() }
    }

    fun inspectElfArch(file: File): String {
        val nameLower = file.name.lowercase()
        if (nameLower.endsWith(".sh")) return "Shell Script (.sh)"
        if (nameLower.endsWith(".py")) return "Python Script (.py)"
        if (nameLower.endsWith(".deb")) return "Pacote Debian (.deb)"
        return try {
            val hdr = ByteArray(20)
            val n = FileInputStream(file).use { it.read(hdr) }
            if (n >= 20 && hdr[0] == 0x7F.toByte() && hdr[1] == 'E'.code.toByte() &&
                hdr[2] == 'L'.code.toByte() && hdr[3] == 'F'.code.toByte()
            ) {
                val eMachine = (hdr[18].toInt() and 0xFF) or ((hdr[19].toInt() and 0xFF) shl 8)
                val baseTag = when (eMachine) {
                    0xB7 -> "ELF ARM64 (aarch64 nativo)"
                    0x3E -> "ELF x86_64 (Box64 Dynarec)"
                    0x03 -> "ELF x86 32-bit (Box86/QEMU)"
                    0x28 -> "ELF ARM 32-bit"
                    else -> "ELF Linux (0x${eMachine.toString(16)})"
                }
                if (nameLower.endsWith(".appimage")) "$baseTag · AppImage" else baseTag
            } else if (nameLower.endsWith(".appimage")) {
                "AppImage Linux"
            } else {
                "Binário / Arquivo Linux"
            }
        } catch (_: Throwable) {
            if (nameLower.endsWith(".appimage")) "AppImage Linux" else "Arquivo Linux"
        }
    }

    fun scanLinuxPrograms(): List<File> {
        val found = mutableListOf<File>()
        val linuxExts = setOf(".appimage", ".sh", ".deb", ".py", ".bin", ".run")
        val skipDirs = setOf(".brains", ".ubuntu-container", "wine-apps")
        val roots = listOf(linuxAppsDir, waylandRootDir)
        for (r in roots) {
            r.walkTopDown().maxDepth(3).onEnter { dir ->
                !skipDirs.contains(dir.name)
            }.filter { f ->
                if (!f.isFile) return@filter false
                val lower = f.name.lowercase()
                if (linuxExts.any { lower.endsWith(it) }) return@filter true
                if (!f.name.contains('.') && f.length() >= 64L) {
                    val hdr = ByteArray(4)
                    val read = runCatching { FileInputStream(f).use { it.read(hdr) } }.getOrDefault(0)
                    return@filter read == 4 &&
                        hdr[0] == 0x7F.toByte() && hdr[1] == 'E'.code.toByte() &&
                        hdr[2] == 'L'.code.toByte() && hdr[3] == 'F'.code.toByte()
                }
                false
            }.forEach { file ->
                if (found.none { it.absolutePath == file.absolutePath }) {
                    found.add(file)
                }
            }
        }
        return found.sortedBy { it.name.lowercase() }
    }

    fun isFullUbuntuInstalled(): Boolean {
        val osRelease = File(rootfsDir, "etc/os-release")
        val bashBin = File(rootfsDir, "bin/bash")
        return osRelease.exists() && bashBin.exists()
    }

    fun probeAarch64Capabilities(): Aarch64HardwareReport {
        val uname = try { Os.uname().machine } catch (_: Throwable) { "aarch64" }
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        val is64 = Process.is64Bit()
        val cores = Runtime.getRuntime().availableProcessors()
        val vmName = System.getProperty("java.vm.name") ?: "Dalvik/ART"
        val vmVer = System.getProperty("java.vm.version") ?: Build.VERSION.SDK_INT.toString()
        val linker64 = File("/system/bin/linker64").exists()
        val vkLib = File("/system/lib64/libvulkan.so").exists() || File("/vendor/lib64/libvulkan.so").exists()

        var vkLevel = -1
        var vkVersion = "indisponível"
        try {
            val feats = context.packageManager.systemAvailableFeatures
            for (f in feats) {
                if (f.name == PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL) {
                    vkLevel = f.version
                } else if (f.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION) {
                    val v = f.version
                    val major = (v ushr 22) and 0x3FF
                    val minor = (v ushr 12) and 0x3FF
                    val patch = v and 0xFFF
                    vkVersion = "$major.$minor.$patch"
                }
            }
        } catch (_: Throwable) {}

        var glVendor = "Android EGL"
        var glRenderer = "OpenGL ES GPU"
        var glVersion = "OpenGL ES 3.x"
        var dpy = EGL14.EGL_NO_DISPLAY
        var surf = EGL14.EGL_NO_SURFACE
        var ctx = EGL14.EGL_NO_CONTEXT
        try {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val vers = IntArray(2)
            if (dpy != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(dpy, vers, 0, vers, 1)) {
                val cfgAttr = intArrayOf(
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE
                )
                val configs = arrayOfNulls<EGLConfig>(1)
                val numCfg = IntArray(1)
                if (EGL14.eglChooseConfig(dpy, cfgAttr, 0, configs, 0, 1, numCfg, 0) && numCfg[0] > 0) {
                    val ctxAttr = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
                    ctx = EGL14.eglCreateContext(dpy, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttr, 0)
                    val pbufAttr = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
                    surf = EGL14.eglCreatePbufferSurface(dpy, configs[0], pbufAttr, 0)
                    if (ctx != EGL14.EGL_NO_CONTEXT && surf != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) {
                        glVendor = GLES20.glGetString(GLES20.GL_VENDOR) ?: glVendor
                        glRenderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: glRenderer
                        glVersion = GLES20.glGetString(GLES20.GL_VERSION) ?: glVersion
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            try {
                if (dpy != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
                    if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
                    EGL14.eglTerminate(dpy)
                }
            } catch (_: Throwable) {}
        }

        return Aarch64HardwareReport(
            machineArch = uname,
            abis = abis,
            is64Bit = is64,
            cpuCores = cores,
            artVmName = vmName,
            artVmVersion = vmVer,
            ndkLinker64Present = linker64,
            vulkanLibPresent = vkLib,
            vulkanLevel = vkLevel,
            vulkanVersion = vkVersion,
            glVendor = glVendor,
            glRenderer = glRenderer,
            glVersion = glVersion
        )
    }

    fun buildGpuEnvExports(gpu: GpuBackend): String {
        return when (gpu) {
            GpuBackend.OPENGL_VULKAN_HYBRID -> """
                export WAYLAND_GPU_BACKEND="opengl_vulkan_hybrid"
                export LIBGL_ALWAYS_SOFTWARE=0
                export EGL_PLATFORM=wayland
                export MESA_GLES_VERSION_OVERRIDE=3.2
                export MESA_LOADER_DRIVER_OVERRIDE=zink
                export GALLIUM_DRIVER=zink
                export ZINK_DESCRIPTORS=lazy
                export GGML_VK_VISIBLE_DEVICES=0
            """.trimIndent()
            GpuBackend.VULKAN -> """
                export WAYLAND_GPU_BACKEND="vulkan"
                export LIBGL_ALWAYS_SOFTWARE=0
                export MESA_LOADER_DRIVER_OVERRIDE=zink
                export GALLIUM_DRIVER=zink
                export ZINK_DESCRIPTORS=lazy
                export GGML_VK_VISIBLE_DEVICES=0
                export VK_LOADER_DEBUG=error
            """.trimIndent()
            GpuBackend.OPENGL_ES -> """
                export WAYLAND_GPU_BACKEND="opengl_es"
                export LIBGL_ALWAYS_SOFTWARE=0
                export EGL_PLATFORM=wayland
                export MESA_GLES_VERSION_OVERRIDE=3.2
                export GALLIUM_DRIVER=virpipe
            """.trimIndent()
            GpuBackend.SOFTWARE_CPU -> """
                export WAYLAND_GPU_BACKEND="software_cpu"
                export LIBGL_ALWAYS_SOFTWARE=1
                export GALLIUM_DRIVER=llvmpipe
            """.trimIndent()
        }
    }

    fun buildGpuInlineEnv(gpu: GpuBackend): String {
        return when (gpu) {
            GpuBackend.OPENGL_VULKAN_HYBRID -> "LIBGL_ALWAYS_SOFTWARE=0 EGL_PLATFORM=wayland MESA_GLES_VERSION_OVERRIDE=3.2 MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink ZINK_DESCRIPTORS=lazy GGML_VK_VISIBLE_DEVICES=0"
            GpuBackend.VULKAN -> "LIBGL_ALWAYS_SOFTWARE=0 MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink ZINK_DESCRIPTORS=lazy GGML_VK_VISIBLE_DEVICES=0"
            GpuBackend.OPENGL_ES -> "LIBGL_ALWAYS_SOFTWARE=0 EGL_PLATFORM=wayland MESA_GLES_VERSION_OVERRIDE=3.2 GALLIUM_DRIVER=virpipe"
            GpuBackend.SOFTWARE_CPU -> "LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe"
        }
    }

    fun initSkeletonIfNeeded() {
        val dirs = listOf(
            "etc", "etc/apt", "etc/waylanddroid", "root", "bin", "usr/bin",
            "tmp", "dev", "proc", "sys", "mnt/waylanddroid", "sdcard"
        )
        for (d in dirs) {
            File(rootfsDir, d).mkdirs()
        }
        val osRelease = File(rootfsDir, "etc/os-release")
        if (!osRelease.exists()) {
            osRelease.writeText(
                "PRETTY_NAME=\"Ubuntu 24.04 LTS (aarch64 Container Bridge)\"\n" +
                    "NAME=\"Ubuntu\"\nVERSION_ID=\"24.04\"\nID=ubuntu\nVERSION_CODENAME=noble\n"
            )
        }
        val resolv = File(rootfsDir, "etc/resolv.conf")
        if (!resolv.exists()) {
            resolv.writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        }
        val hosts = File(rootfsDir, "etc/hosts")
        if (!hosts.exists()) {
            hosts.writeText("127.0.0.1 localhost\n::1 localhost\n")
        }
        val bashrc = File(rootfsDir, "root/.bashrc")
        if (!bashrc.exists()) {
            bashrc.writeText(
                "export WAYLAND_DISPLAY=wayland-0\n" +
                    "export XDG_RUNTIME_DIR=/tmp/wayland-runtime\n" +
                    "[ -f /etc/waylanddroid/gpu.env ] && . /etc/waylanddroid/gpu.env\n" +
                    "export PS1=\"root@ubuntu-aarch64:\\w# \"\n"
            )
        }
        val waylandSample = File(rootfsDir, "root/hello_wayland.c")
        if (!waylandSample.exists()) {
            waylandSample.writeText(
                "#include <stdio.h>\nint main(void) { printf(\"Ubuntu aarch64 -> Android ART/NDK + OpenGL/Vulkan\\n\"); return 0; }\n"
            )
        }
        writeProotMetadata(GpuBackend.OPENGL_VULKAN_HYBRID)
    }

    fun writeProotMetadata(gpu: GpuBackend = GpuBackend.OPENGL_VULKAN_HYBRID) {
        val gpuEnvFile = File(rootfsDir, "etc/waylanddroid/gpu.env")
        gpuEnvFile.parentFile?.mkdirs()
        gpuEnvFile.writeText(buildGpuEnvExports(gpu) + "\n")

        val prootScript = buildProotLaunchScript(gpu)
        File(containerMetaDir, "run_ubuntu_proot.sh").writeText(prootScript)

        val hw = probeAarch64Capabilities()
        val meta = JSONObject().apply {
            put("distro", "Ubuntu 24.04 LTS (noble aarch64)")
            put("arch", hw.machineArch)
            put("abis", hw.abis)
            put("artVm", "${hw.artVmName} ${hw.artVmVersion}")
            put("ndkLinker64", hw.ndkLinker64Present)
            put("gpuBackend", gpu.id)
            put("glRenderer", hw.glRenderer)
            put("glVersion", hw.glVersion)
            put("vulkanVersion", hw.vulkanVersion)
            put("vulkanLevel", hw.vulkanLevel)
            put("rootfsPath", rootfsDir.absolutePath)
            put("sharedBind", waylandRootDir.absolutePath)
            put("fullRootfsReady", isFullUbuntuInstalled())
            put("imageUrl", UBUNTU_BASE_ARM64_URL)
        }
        File(containerMetaDir, "container.json").writeText(meta.toString(2))
    }

    fun getLanIpAddresses(): List<String> {
        val ranked = mutableListOf<Pair<Int, String>>()
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val activeNet = cm.activeNetwork
                val lp = cm.getLinkProperties(activeNet)
                val iface = lp?.interfaceName?.lowercase() ?: ""
                val ifaceScore = when {
                    iface.startsWith("wlan") || iface.startsWith("ap") || iface.startsWith("swlan") || iface.startsWith("softap") -> 0
                    iface.startsWith("eth") || iface.startsWith("rndis") || iface.startsWith("usb") -> 1
                    else -> 2
                }
                lp?.linkAddresses?.forEach { la ->
                    val addr = la.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { ranked.add(ifaceScore to it) }
                    }
                }
            }
        } catch (_: Throwable) {}

        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val ni = ifaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val name = (ni.name ?: "").lowercase()
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress ?: continue
                        val isLanRange = ip.startsWith("192.168.") || ip.startsWith("10.") ||
                            (ip.startsWith("172.") && (ip.split(".").getOrNull(1)?.toIntOrNull() ?: 0) in 16..31)
                        val score = when {
                            name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap") -> 0
                            name.startsWith("eth") || name.startsWith("rndis") || name.startsWith("usb") -> 1
                            isLanRange && !name.startsWith("rmnet") && !name.startsWith("ccmni") && !name.startsWith("tun") -> 2
                            isLanRange -> 4
                            else -> 6
                        }
                        ranked.add(score to ip)
                    }
                }
            }
        } catch (_: Throwable) {}

        return ranked
            .sortedBy { it.first }
            .map { it.second }
            .distinct()
    }

    private fun readListeningPortsFromProc(): Pair<List<Int>, Set<Int>> {
        val allPorts = linkedSetOf<Int>()
        val wildcardPorts = linkedSetOf<Int>()
        for (procPath in listOf("/proc/net/tcp", "/proc/net/tcp6")) {
            try {
                val f = File(procPath)
                if (!f.canRead()) continue
                f.bufferedReader().useLines { lines ->
                    lines.drop(1).forEach { rawLine ->
                        val parts = rawLine.trim().split(Regex("\\s+"))
                        if (parts.size < 4) return@forEach
                        val state = parts[3]
                        if (state != "0A") return@forEach // TCP_LISTEN
                        val localParts = parts[1].split(":")
                        if (localParts.size != 2) return@forEach
                        val addrHex = localParts[0]
                        val port = localParts[1].toIntOrNull(16) ?: return@forEach
                        if (port in 1024..65535) {
                            allPorts.add(port)
                            if (addrHex == "00000000" || addrHex == "00000000000000000000000000000000") {
                                wildcardPorts.add(port)
                            }
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        return allPorts.toList() to wildcardPorts
    }

    private fun isTcpPortOpen(host: String, port: Int, timeoutMs: Int = 200): Boolean {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun probeLlamaHttpEndpoint(host: String, port: Int): Boolean {
        if (!isTcpPortOpen(host, port, 200)) return false
        for (path in listOf("/health", "/props", "/v1/models", "/")) {
            try {
                val conn = (URL("http://$host:$port$path").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 350
                    readTimeout = 450
                    instanceFollowRedirects = false
                }
                val code = conn.responseCode
                val serverHdr = (conn.getHeaderField("Server") ?: "").lowercase()
                val bodySample = runCatching {
                    val stream = if (code < 400) conn.inputStream else conn.errorStream
                    stream?.bufferedReader()?.readText()?.take(400)?.lowercase() ?: ""
                }.getOrDefault("")
                conn.disconnect()
                if (path == "/health" && (code in 200..299 || code == 503)) {
                    if (bodySample.isEmpty() || bodySample.contains("status") || bodySample.contains("ok") || bodySample.contains("loading")) {
                        return true
                    }
                }
                if (serverHdr.contains("llama") || bodySample.contains("llama") || bodySample.contains("model") || bodySample.contains("qwen") || (path == "/v1/models" && code in 200..299)) {
                    return true
                }
            } catch (_: Throwable) {}
        }
        return false
    }

    fun detectLlamafileEndpoint(preferredPort: Int = 8080): LlamafileEndpointDetection {
        val lanIps = getLanIpAddresses()
        val primaryIp = lanIps.firstOrNull()
        val (procPorts, wildcardPorts) = readListeningPortsFromProc()

        val candidates = linkedSetOf<Int>()
        if (BridgeSessionService.isServerRunning) candidates.add(BridgeSessionService.serverPort)
        if (BridgeSessionService.isForwarderRunning) {
            candidates.add(BridgeSessionService.forwarderTargetPort)
            candidates.add(BridgeSessionService.forwarderPublicPort)
        }
        candidates.add(preferredPort.coerceIn(1024, 65535))
        procPorts.forEach { candidates.add(it) }
        listOf(8080, 8081, 8082, 8000, 8088, 5000, 11434, 7860, 3000).forEach { candidates.add(it) }

        var detectedPort: Int? = null
        var source = "nenhum ativo"
        for (p in candidates) {
            if (probeLlamaHttpEndpoint("127.0.0.1", p)) {
                detectedPort = p
                source = when {
                    BridgeSessionService.isServerRunning && BridgeSessionService.serverPort == p -> "2º plano (BridgeSessionService)"
                    procPorts.contains(p) -> "/proc/net/tcp + HTTP llamafile"
                    else -> "sonda HTTP llama-server/llamafile"
                }
                break
            }
        }

        if (detectedPort == null && primaryIp != null) {
            for (p in candidates) {
                if (probeLlamaHttpEndpoint(primaryIp, p)) {
                    detectedPort = p
                    source = "interface LAN $primaryIp"
                    break
                }
            }
        }

        val effectivePort = detectedPort ?: if (BridgeSessionService.isServerRunning) BridgeSessionService.serverPort else null
        val lanReachable = effectivePort != null && (
            wildcardPorts.contains(effectivePort) ||
                (BridgeSessionService.isForwarderRunning && BridgeSessionService.forwarderTargetPort == effectivePort) ||
                (primaryIp != null && isTcpPortOpen(primaryIp, effectivePort, 220))
            )

        val displayPort = effectivePort ?: preferredPort.coerceIn(1024, 65535)
        val summaryUrl = if (primaryIp != null) "http://$primaryIp:$displayPort" else "http://127.0.0.1:$displayPort"

        return LlamafileEndpointDetection(
            lanIps = lanIps,
            primaryLanIp = primaryIp,
            activePort = effectivePort,
            listeningPorts = procPorts,
            lanReachable = lanReachable,
            source = source,
            summaryUrl = summaryUrl
        )
    }

    fun buildProotLaunchScript(
        gpu: GpuBackend = GpuBackend.OPENGL_VULKAN_HYBRID,
        exposeLan: Boolean = false,
        port: Int = 8080
    ): String {
        val rootPath = rootfsDir.absolutePath
        val sharedPath = waylandRootDir.absolutePath
        val gpuInline = buildGpuInlineEnv(gpu)
        val bindHost = if (exposeLan) "0.0.0.0" else "127.0.0.1"
        val lanIps = getLanIpAddresses()
        val lanBanner = if (exposeLan) {
            val shownIp = lanIps.firstOrNull() ?: "IP_DO_CELULAR"
            "echo '=== Ubuntu aarch64 pronto · Rede LAN EXPOSTA: http://$shownIp:$port (0.0.0.0:$port) ===';"
        } else {
            ""
        }
        return """
            pkg update -y >/dev/null 2>&1 || true
            command -v proot >/dev/null 2>&1 || pkg install -y proot wget curl tar
            UBUNTU_ROOT="${'$'}HOME/ubuntu-rootfs"
            [ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
            [ -w "$rootPath" ] && [ -f "$rootPath/bin/bash" ] && UBUNTU_ROOT="$rootPath"
            TMP_WORK="${'$'}{TMPDIR:-${'$'}HOME/.tmp}"
            mkdir -p "${'$'}TMP_WORK" "${'$'}UBUNTU_ROOT/root/.brains/models" "${'$'}UBUNTU_ROOT/etc" "${'$'}UBUNTU_ROOT/tmp" || exit 1
            if [ ! -f "${'$'}UBUNTU_ROOT/bin/bash" ]; then
              cd "${'$'}UBUNTU_ROOT" || exit 1
              curl -fL --retry 3 -C - -o "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" "$UBUNTU_BASE_ARM64_URL"
              proot --link2symlink -0 tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || true
              rm -f "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz"
            fi
            echo "nameserver 8.8.8.8" > "${'$'}UBUNTU_ROOT/etc/resolv.conf"
            $lanBanner
            BIND_ARGS="-b /dev -b /proc -b /sys"
            [ -r /sdcard ] && BIND_ARGS="${'$'}BIND_ARGS -b /sdcard:/sdcard"
            [ -r "$sharedPath" ] && BIND_ARGS="${'$'}BIND_ARGS -b $sharedPath:/mnt/waylanddroid"
            mkdir -p "${'$'}HOME/WaylandDroid/.brains/models"
            BIND_ARGS="${'$'}BIND_ARGS -b ${'$'}HOME/WaylandDroid:/mnt/termux_waylanddroid"
            proot --link2symlink -0 -r "${'$'}UBUNTU_ROOT" ${'$'}BIND_ARGS -w /root /usr/bin/env -i HOME=/root TERM=xterm-256color WAYLAND_DISPLAY=wayland-0 UBUNTU_BIND_HOST=$bindHost UBUNTU_EXPOSED_PORT=$port $gpuInline PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash --login
        """.trimIndent()
    }

    fun buildProotInstallToolchainScript(gpu: GpuBackend = GpuBackend.OPENGL_VULKAN_HYBRID): String {
        val rootPath = rootfsDir.absolutePath
        val sharedPath = waylandRootDir.absolutePath
        val gpuInline = buildGpuInlineEnv(gpu)
        return """
            pkg update -y >/dev/null 2>&1 || true
            command -v proot >/dev/null 2>&1 || pkg install -y proot wget curl tar clang make cmake git unzip
            UBUNTU_ROOT="${'$'}HOME/ubuntu-rootfs"
            [ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
            [ -w "$rootPath" ] && [ -f "$rootPath/bin/bash" ] && UBUNTU_ROOT="$rootPath"
            TMP_WORK="${'$'}{TMPDIR:-${'$'}HOME/.tmp}"
            mkdir -p "${'$'}TMP_WORK" "${'$'}UBUNTU_ROOT/root/.brains/models" "${'$'}UBUNTU_ROOT/etc" "${'$'}UBUNTU_ROOT/tmp" || exit 1
            if [ ! -f "${'$'}UBUNTU_ROOT/bin/bash" ]; then
              cd "${'$'}UBUNTU_ROOT" || exit 1
              curl -fL --retry 3 -C - -o "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" "$UBUNTU_BASE_ARM64_URL"
              proot --link2symlink -0 tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || true
              rm -f "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz"
            fi
            echo "nameserver 8.8.8.8" > "${'$'}UBUNTU_ROOT/etc/resolv.conf"
            BIND_ARGS="-b /dev -b /proc -b /sys"
            [ -r /sdcard ] && BIND_ARGS="${'$'}BIND_ARGS -b /sdcard:/sdcard"
            [ -r "$sharedPath" ] && BIND_ARGS="${'$'}BIND_ARGS -b $sharedPath:/mnt/waylanddroid"
            proot --link2symlink -0 -r "${'$'}UBUNTU_ROOT" ${'$'}BIND_ARGS -w /root /usr/bin/env -i HOME=/root TMPDIR=/tmp DEBIAN_FRONTEND=noninteractive $gpuInline PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -lc '
              apt-get update && apt-get install -y g++ gcc build-essential cmake pkg-config git curl wget unzip ca-certificates libvulkan1 mesa-vulkan-drivers libgl1-mesa-dev &&
              echo "=== GCC/G++ Ubuntu aarch64 pronto ===" &&
              g++ --version | head -n1 &&
              if [ ! -x /usr/local/bin/llama-server ]; then
                echo "=== Compilando llama-server ARM64 nativo no Ubuntu (com g++/cmake) ===" &&
                mkdir -p /root/src && cd /root/src &&
                ([ -d llama.cpp ] || git clone --depth 1 https://github.com/ggml-org/llama.cpp) &&
                cd llama.cpp &&
                cmake -B build -DBUILD_SHARED_LIBS=OFF -DLLAMA_CURL=OFF -DCMAKE_BUILD_TYPE=Release &&
                cmake --build build --target llama-server -j"$(nproc)" &&
                cp build/bin/llama-server /usr/local/bin/llama-server && chmod 755 /usr/local/bin/llama-server
              fi &&
              /usr/local/bin/llama-server --version || true
            '
        """.trimIndent()
    }

    fun buildProotRunBrainScript(
        modelFileName: String,
        outputLlamafileName: String,
        modelUrl: String,
        gpu: GpuBackend = GpuBackend.OPENGL_VULKAN_HYBRID,
        bindHost: String = "127.0.0.1",
        port: Int = 8080
    ): String {
        val rootPath = rootfsDir.absolutePath
        val sharedPath = waylandRootDir.absolutePath
        val gpuInline = buildGpuInlineEnv(gpu)
        val ngl = if (gpu == GpuBackend.VULKAN || gpu == GpuBackend.OPENGL_VULKAN_HYBRID) "20" else "0"
        val safeHost = if (bindHost == "0.0.0.0") "0.0.0.0" else "127.0.0.1"
        val safePort = port.coerceIn(1024, 65535)
        val lanIps = getLanIpAddresses()
        val lanHint = if (safeHost == "0.0.0.0") {
            val ip = lanIps.firstOrNull() ?: "IP_DO_CELULAR"
            "echo '=== PORTA EXPOSTA NA REDE LAN: http://$ip:$safePort (bind 0.0.0.0:$safePort) ==='"
        } else {
            "echo '=== Servidor local Ubuntu: http://127.0.0.1:$safePort ==='"
        }
        return """
            pkg update -y >/dev/null 2>&1 || true
            command -v proot >/dev/null 2>&1 || pkg install -y proot wget curl tar unzip
            UBUNTU_ROOT="${'$'}HOME/ubuntu-rootfs"
            [ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
            [ -w "$rootPath" ] && [ -f "$rootPath/bin/bash" ] && UBUNTU_ROOT="$rootPath"
            TMP_WORK="${'$'}{TMPDIR:-${'$'}HOME/.tmp}"
            mkdir -p "${'$'}TMP_WORK" "${'$'}UBUNTU_ROOT/root/.brains/models" "${'$'}UBUNTU_ROOT/etc" "${'$'}UBUNTU_ROOT/tmp" || exit 1
            if [ ! -f "${'$'}UBUNTU_ROOT/bin/bash" ]; then
              cd "${'$'}UBUNTU_ROOT" || exit 1
              curl -fL --retry 3 -C - -o "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" "$UBUNTU_BASE_ARM64_URL"
              proot --link2symlink -0 tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || true
              rm -f "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz"
            fi
            echo "nameserver 8.8.8.8" > "${'$'}UBUNTU_ROOT/etc/resolv.conf"
            cd "${'$'}UBUNTU_ROOT/root/.brains" || exit 1
            MODEL_FOUND=""
            for p in "./models/$modelFileName" "$sharedPath/.brains/models/$modelFileName" "/sdcard/WaylandDroid/.brains/models/$modelFileName" "/storage/emulated/0/WaylandDroid/.brains/models/$modelFileName" "${'$'}HOME/storage/shared/WaylandDroid/.brains/models/$modelFileName" "${'$'}HOME/WaylandDroid/.brains/models/$modelFileName" "${'$'}HOME/WaylandAndroid/.brains/models/$modelFileName"; do
              if [ -r "${'$'}p" ] && [ -s "${'$'}p" ]; then MODEL_FOUND="${'$'}p"; break; fi
            done
            LLAMA_FOUND=""
            for l in "./$outputLlamafileName" "$sharedPath/.brains/$outputLlamafileName" "/sdcard/WaylandDroid/.brains/$outputLlamafileName" "/storage/emulated/0/WaylandDroid/.brains/$outputLlamafileName" "${'$'}HOME/storage/shared/WaylandDroid/.brains/$outputLlamafileName" "${'$'}HOME/WaylandDroid/.brains/$outputLlamafileName" "${'$'}HOME/WaylandAndroid/.brains/$outputLlamafileName"; do
              if [ -r "${'$'}l" ] && [ -s "${'$'}l" ]; then LLAMA_FOUND="${'$'}l"; break; fi
            done
            if [ -n "${'$'}LLAMA_FOUND" ] && [ ! -s "./$outputLlamafileName" ]; then
              cp "${'$'}LLAMA_FOUND" "./$outputLlamafileName" 2>/dev/null && chmod 755 "./$outputLlamafileName" || true
            fi
            if [ -n "${'$'}MODEL_FOUND" ] && [ ! -s "./models/$modelFileName" ]; then
              cp "${'$'}MODEL_FOUND" "./models/$modelFileName" 2>/dev/null || true
            fi
            if [ ! -s "./models/$modelFileName" ] && [ -s "./$outputLlamafileName" ]; then
              command -v unzip >/dev/null 2>&1 || pkg install -y unzip
              unzip -o "./$outputLlamafileName" '*.gguf' -d ./models >/dev/null 2>&1 || true
            fi
            if [ ! -s "./models/$modelFileName" ]; then
              EXISTING_GGUF=$(ls -S ./models/*.gguf 2>/dev/null | head -n1)
              if [ -n "${'$'}EXISTING_GGUF" ] && [ -s "${'$'}EXISTING_GGUF" ]; then
                cp "${'$'}EXISTING_GGUF" "./models/$modelFileName" 2>/dev/null || ln -sf "${'$'}(basename "${'$'}EXISTING_GGUF")" "./models/$modelFileName"
              else
                echo "Baixando $modelFileName ($modelUrl)..."
                curl -fL --retry 3 -C - -o "./models/$modelFileName.part" "$modelUrl" && mv "./models/$modelFileName.part" "./models/$modelFileName"
              fi
            fi
            $lanHint
            BIND_ARGS="-b /dev -b /proc -b /sys"
            [ -r /sdcard ] && BIND_ARGS="${'$'}BIND_ARGS -b /sdcard:/sdcard"
            [ -r "$sharedPath" ] && BIND_ARGS="${'$'}BIND_ARGS -b $sharedPath:/mnt/waylanddroid"
            if [ -x "${'$'}UBUNTU_ROOT/usr/local/bin/llama-server" ] && [ -s "${'$'}UBUNTU_ROOT/root/.brains/models/$modelFileName" ]; then
              proot --link2symlink -0 -r "${'$'}UBUNTU_ROOT" ${'$'}BIND_ARGS -w /root/.brains /usr/bin/env -i HOME=/root TMPDIR=/tmp $gpuInline PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /usr/local/bin/llama-server -m "/root/.brains/models/$modelFileName" -c 2048 -t 4 -ngl $ngl --port $safePort --host $safeHost && exit 0
            fi
            if [ -s "${'$'}UBUNTU_ROOT/root/.brains/$outputLlamafileName" ]; then
              proot --link2symlink -0 -r "${'$'}UBUNTU_ROOT" ${'$'}BIND_ARGS -w /root/.brains /usr/bin/env -i HOME=/root TMPDIR=/tmp $gpuInline PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -lc "sh /root/.brains/$outputLlamafileName --server --nobrowser -ngl $ngl --host $safeHost --port $safePort" && exit 0
            fi
            command -v llama-server >/dev/null 2>&1 || pkg install -y llama-cpp
            [ -s "${'$'}UBUNTU_ROOT/root/.brains/models/$modelFileName" ] && llama-server -m "${'$'}UBUNTU_ROOT/root/.brains/models/$modelFileName" -c 2048 -t 4 -ngl $ngl --port $safePort --host $safeHost || echo "ERRO: Modelo $modelFileName não encontrado."
        """.trimIndent()
    }

    fun buildProotExposePortScript(
        publicPort: Int = 8080,
        targetPort: Int = 8080,
        gpu: GpuBackend = GpuBackend.OPENGL_VULKAN_HYBRID
    ): String {
        val rootPath = rootfsDir.absolutePath
        val sharedPath = waylandRootDir.absolutePath
        val gpuInline = buildGpuInlineEnv(gpu)
        val pOut = publicPort.coerceIn(1024, 65535)
        val pIn = targetPort.coerceIn(1024, 65535)
        val lanIps = getLanIpAddresses()
        val ipShow = lanIps.firstOrNull() ?: "IP_DO_CELULAR"
        return """
            pkg update -y >/dev/null 2>&1 || true
            command -v socat >/dev/null 2>&1 || pkg install -y socat || true
            echo "=== Expondo Container Ubuntu na Rede LAN: http://$ipShow:$pOut -> 127.0.0.1:$pIn ==="
            if command -v socat >/dev/null 2>&1; then
              socat TCP-LISTEN:$pOut,bind=0.0.0.0,fork,reuseaddr TCP:127.0.0.1:$pIn
            else
              UBUNTU_ROOT="${'$'}HOME/ubuntu-rootfs"
              [ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
              [ -w "$rootPath" ] && [ -f "$rootPath/bin/bash" ] && UBUNTU_ROOT="$rootPath"
              BIND_ARGS="-b /dev -b /proc -b /sys"
              [ -r "$sharedPath" ] && BIND_ARGS="${'$'}BIND_ARGS -b $sharedPath:/mnt/waylanddroid"
              proot --link2symlink -0 -r "${'$'}UBUNTU_ROOT" ${'$'}BIND_ARGS -w /root /usr/bin/env -i HOME=/root TMPDIR=/tmp $gpuInline PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -lc "command -v socat >/dev/null 2>&1 || (apt-get update && apt-get install -y socat); socat TCP-LISTEN:$pOut,bind=0.0.0.0,fork,reuseaddr TCP:127.0.0.1:$pIn"
            fi
        """.trimIndent()
    }

    fun buildWineInlineEnv(
        renderer: WineRenderer = WineRenderer.DXVK_VULKAN,
        desktopRes: String = "1280x720"
    ): String {
        val safeRes = if (Regex("^\\d{3,4}x\\d{3,4}$").matches(desktopRes.trim())) desktopRes.trim() else "1280x720"
        return when (renderer) {
            WineRenderer.DXVK_VULKAN -> "WINEPREFIX=/root/.wine WINEARCH=win64 WINEDLLOVERRIDES=\"d3d11,d3d10core,dxgi,d3d9=n,b\" DXVK_HUD=fps,devinfo BOX64_DYNAREC=1 BOX64_DYNAREC_BIGBLOCK=1 WINEDROID_RES=$safeRes"
            WineRenderer.WINED3D_ZINK -> "WINEPREFIX=/root/.wine WINEARCH=win64 MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink BOX64_DYNAREC=1 WINEDROID_RES=$safeRes"
            WineRenderer.VIRGL_OPENGL -> "WINEPREFIX=/root/.wine WINEARCH=win64 GALLIUM_DRIVER=virpipe MESA_GLES_VERSION_OVERRIDE=3.2 BOX64_DYNAREC=1 WINEDROID_RES=$safeRes"
            WineRenderer.SOFTWARE_GDI -> "WINEPREFIX=/root/.wine WINEARCH=win64 LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe BOX64_DYNAREC=1 WINEDROID_RES=$safeRes"
        }
    }

    fun buildProotInstallWineBox64Script(
        gpu: GpuBackend = GpuBackend.OPENGL_VULKAN_HYBRID,
        renderer: WineRenderer = WineRenderer.DXVK_VULKAN
    ): String {
        val rootPath = rootfsDir.absolutePath
        val sharedPath = waylandRootDir.absolutePath
        val gpuInline = buildGpuInlineEnv(gpu)
        val wineInline = buildWineInlineEnv(renderer)
        return """
            pkg update -y >/dev/null 2>&1 || true
            command -v proot >/dev/null 2>&1 || pkg install -y proot wget curl tar xz-utils unzip
            UBUNTU_ROOT="${'$'}HOME/ubuntu-rootfs"
            [ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
            [ -w "$rootPath" ] && [ -f "$rootPath/bin/bash" ] && UBUNTU_ROOT="$rootPath"
            TMP_WORK="${'$'}{TMPDIR:-${'$'}HOME/.tmp}"
            mkdir -p "${'$'}TMP_WORK" "${'$'}UBUNTU_ROOT/root/.wine" "${'$'}UBUNTU_ROOT/etc" "${'$'}UBUNTU_ROOT/tmp" || exit 1
            if [ ! -f "${'$'}UBUNTU_ROOT/bin/bash" ]; then
              cd "${'$'}UBUNTU_ROOT" || exit 1
              curl -fL --retry 3 -C - -o "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" "$UBUNTU_BASE_ARM64_URL"
              proot --link2symlink -0 tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || true
              rm -f "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz"
            fi
            echo "nameserver 8.8.8.8" > "${'$'}UBUNTU_ROOT/etc/resolv.conf"
            BIND_ARGS="-b /dev -b /proc -b /sys"
            [ -r /sdcard ] && BIND_ARGS="${'$'}BIND_ARGS -b /sdcard:/sdcard"
            [ -r "$sharedPath" ] && BIND_ARGS="${'$'}BIND_ARGS -b $sharedPath:/mnt/waylanddroid"
            proot --link2symlink -0 -r "${'$'}UBUNTU_ROOT" ${'$'}BIND_ARGS -w /root /usr/bin/env -i HOME=/root TMPDIR=/tmp DEBIAN_FRONTEND=noninteractive $gpuInline $wineInline PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -lc '
              apt-get update && apt-get install -y wine wine64 cabextract winetricks mesa-vulkan-drivers libvulkan1 x11-apps xterm xvfb curl wget unzip ca-certificates &&
              if ! command -v box64 >/dev/null 2>&1; then
                apt-get install -y box64 || true
              fi &&
              echo "=== WineDroid Runtime Pronto ===" &&
              wine --version || true &&
              (command -v box64 >/dev/null 2>&1 && box64 --version || echo "box64: instale via PPA box64 ou compile ARM64 se necessário") &&
              wineboot --init || true
            '
        """.trimIndent()
    }

    fun buildProotRunWineExeScript(
        exeTarget: String = "winecfg",
        gpu: GpuBackend = GpuBackend.OPENGL_VULKAN_HYBRID,
        renderer: WineRenderer = WineRenderer.DXVK_VULKAN,
        desktopRes: String = "1280x720"
    ): String {
        val rootPath = rootfsDir.absolutePath
        val sharedPath = waylandRootDir.absolutePath
        val gpuInline = buildGpuInlineEnv(gpu)
        val safeRes = if (Regex("^\\d{3,4}x\\d{3,4}$").matches(desktopRes.trim())) desktopRes.trim() else "1280x720"
        val wineInline = buildWineInlineEnv(renderer, safeRes)
        val cleanTarget = exeTarget.trim().ifEmpty { "winecfg" }
        val escapedTarget = cleanTarget.replace("'", "'\"'\"'")
        return """
            pkg update -y >/dev/null 2>&1 || true
            command -v proot >/dev/null 2>&1 || pkg install -y proot wget curl tar
            UBUNTU_ROOT="${'$'}HOME/ubuntu-rootfs"
            [ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
            [ -w "$rootPath" ] && [ -f "$rootPath/bin/bash" ] && UBUNTU_ROOT="$rootPath"
            BIND_ARGS="-b /dev -b /proc -b /sys"
            [ -r /sdcard ] && BIND_ARGS="${'$'}BIND_ARGS -b /sdcard:/sdcard"
            [ -r "$sharedPath" ] && BIND_ARGS="${'$'}BIND_ARGS -b $sharedPath:/mnt/waylanddroid"
            mkdir -p "${'$'}HOME/WaylandDroid/wine-apps"
            BIND_ARGS="${'$'}BIND_ARGS -b ${'$'}HOME/WaylandDroid:/mnt/termux_waylanddroid"
            proot --link2symlink -0 -r "${'$'}UBUNTU_ROOT" ${'$'}BIND_ARGS -w /mnt/waylanddroid/wine-apps /usr/bin/env -i HOME=/root TMPDIR=/tmp WAYLAND_DISPLAY=wayland-0 DISPLAY=:0 $gpuInline $wineInline PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -lc '
              TARGET="$escapedTarget"
              if [ -f "/mnt/waylanddroid/wine-apps/$escapedTarget" ]; then
                TARGET="/mnt/waylanddroid/wine-apps/$escapedTarget"
              elif [ -f "/mnt/waylanddroid/$escapedTarget" ]; then
                TARGET="/mnt/waylanddroid/$escapedTarget"
              fi
              echo "=== WineDroid: Executando $escapedTarget ($safeRes) ==="
              if command -v wine >/dev/null 2>&1; then
                wine explorer /desktop=WineDroid,$safeRes "${'$'}TARGET"
              else
                echo "Wine não encontrado no Ubuntu PRoot. Execute primeiro: Instalar Wine + Box64 + DXVK."
              fi
            '
        """.trimIndent()
    }

    fun buildProotInstallLinuxTranslatorScript(
        gpu: GpuBackend = GpuBackend.OPENGL_VULKAN_HYBRID
    ): String {
        val rootPath = rootfsDir.absolutePath
        val sharedPath = waylandRootDir.absolutePath
        val gpuInline = buildGpuInlineEnv(gpu)
        return """
            pkg update -y >/dev/null 2>&1 || true
            command -v proot >/dev/null 2>&1 || pkg install -y proot wget curl tar xz-utils unzip
            UBUNTU_ROOT="${'$'}HOME/ubuntu-rootfs"
            [ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
            [ -w "$rootPath" ] && [ -f "$rootPath/bin/bash" ] && UBUNTU_ROOT="$rootPath"
            TMP_WORK="${'$'}{TMPDIR:-${'$'}HOME/.tmp}"
            mkdir -p "${'$'}TMP_WORK" "${'$'}UBUNTU_ROOT/root" "${'$'}UBUNTU_ROOT/etc" "${'$'}UBUNTU_ROOT/tmp" || exit 1
            if [ ! -f "${'$'}UBUNTU_ROOT/bin/bash" ]; then
              cd "${'$'}UBUNTU_ROOT" || exit 1
              curl -fL --retry 3 -C - -o "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" "$UBUNTU_BASE_ARM64_URL"
              proot --link2symlink -0 tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || tar -xzf "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz" || true
              rm -f "${'$'}TMP_WORK/ubuntu-base-arm64.tar.gz"
            fi
            echo "nameserver 8.8.8.8" > "${'$'}UBUNTU_ROOT/etc/resolv.conf"
            BIND_ARGS="-b /dev -b /proc -b /sys"
            [ -r /sdcard ] && BIND_ARGS="${'$'}BIND_ARGS -b /sdcard:/sdcard"
            [ -r "$sharedPath" ] && BIND_ARGS="${'$'}BIND_ARGS -b $sharedPath:/mnt/waylanddroid"
            proot --link2symlink -0 -r "${'$'}UBUNTU_ROOT" ${'$'}BIND_ARGS -w /root /usr/bin/env -i HOME=/root TMPDIR=/tmp DEBIAN_FRONTEND=noninteractive $gpuInline PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -lc '
              apt-get update && apt-get install -y gcc g++ make cmake pkg-config file patchelf curl wget unzip ca-certificates \
                libwayland-client0 libwayland-egl1 libxkbcommon0 libvulkan1 mesa-vulkan-drivers libgl1-mesa-dri \
                xwayland xterm x11-apps dbus-x11 libgtk-3-0 libsdl2-2.0-0 &&
              apt-get install -y box64 || true &&
              echo "=== Tradutor Linux (ARM64 + Box64 + Wayland/X11) Pronto ===" &&
              uname -m && (command -v box64 >/dev/null 2>&1 && box64 --version || echo "box64 opcional: disponivel via PPA se precisar rodar binarios x86_64")
            '
        """.trimIndent()
    }

    fun buildProotRunLinuxProgramScript(
        programTarget: String = "xterm",
        gpu: GpuBackend = GpuBackend.OPENGL_VULKAN_HYBRID,
        abiMode: LinuxAbiMode = LinuxAbiMode.AUTO
    ): String {
        val rootPath = rootfsDir.absolutePath
        val sharedPath = waylandRootDir.absolutePath
        val gpuInline = buildGpuInlineEnv(gpu)
        val cleanTarget = programTarget.trim().ifEmpty { "xterm" }
        val escapedTarget = cleanTarget.replace("'", "'\"'\"'")
        val forceBox64 = if (abiMode == LinuxAbiMode.X86_64_BOX64) "1" else "0"
        return """
            pkg update -y >/dev/null 2>&1 || true
            command -v proot >/dev/null 2>&1 || pkg install -y proot wget curl tar
            UBUNTU_ROOT="${'$'}HOME/ubuntu-rootfs"
            [ -d "/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu/bin" ] && UBUNTU_ROOT="/data/data/com.termux/files/usr/var/lib/proot-distro/installed-rootfs/ubuntu"
            [ -w "$rootPath" ] && [ -f "$rootPath/bin/bash" ] && UBUNTU_ROOT="$rootPath"
            BIND_ARGS="-b /dev -b /proc -b /sys"
            [ -r /sdcard ] && BIND_ARGS="${'$'}BIND_ARGS -b /sdcard:/sdcard"
            [ -r "$sharedPath" ] && BIND_ARGS="${'$'}BIND_ARGS -b $sharedPath:/mnt/waylanddroid"
            mkdir -p "${'$'}HOME/WaylandDroid/linux-apps"
            BIND_ARGS="${'$'}BIND_ARGS -b ${'$'}HOME/WaylandDroid:/mnt/termux_waylanddroid"
            proot --link2symlink -0 -r "${'$'}UBUNTU_ROOT" ${'$'}BIND_ARGS -w /mnt/waylanddroid/linux-apps /usr/bin/env -i HOME=/root TMPDIR=/tmp WAYLAND_DISPLAY=wayland-0 DISPLAY=:0 XDG_RUNTIME_DIR=/tmp/wayland-runtime BOX64_DYNAREC=1 $gpuInline PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin /bin/bash -lc '
              TARGET="$escapedTarget"
              if [ -f "/mnt/waylanddroid/linux-apps/$escapedTarget" ]; then
                TARGET="/mnt/waylanddroid/linux-apps/$escapedTarget"
              elif [ -f "/mnt/waylanddroid/$escapedTarget" ]; then
                TARGET="/mnt/waylanddroid/$escapedTarget"
              fi
              echo "=== Tradutor Linux (${abiMode.id}): executando ${'$'}TARGET ==="
              if [ -f "${'$'}TARGET" ]; then
                chmod +x "${'$'}TARGET" 2>/dev/null || true
                case "${'$'}TARGET" in
                  *.deb)
                    apt-get update && apt-get install -y "${'$'}TARGET"
                    exit 0
                    ;;
                  *.sh)
                    bash "${'$'}TARGET"
                    exit 0
                    ;;
                  *.py)
                    python3 "${'$'}TARGET"
                    exit 0
                    ;;
                  *.AppImage|*.appimage)
                    export APPIMAGE_EXTRACT_AND_RUN=1
                    ;;
                esac
                FILE_INFO="$(file "${'$'}TARGET" 2>/dev/null || true)"
                if [ "$forceBox64" = "1" ] || echo "${'$'}FILE_INFO" | grep -qiE "x86-64|x86_64|AMD64"; then
                  if command -v box64 >/dev/null 2>&1; then
                    box64 "${'$'}TARGET"
                  else
                    echo "Binário x86_64 detectado mas box64 não está instalado. Toque em Instalar Tradutor Linux + Box64."
                  fi
                else
                  "${'$'}TARGET"
                fi
              else
                if [ "$forceBox64" = "1" ] && command -v box64 >/dev/null 2>&1; then
                  box64 ${'$'}TARGET
                else
                  ${'$'}TARGET
                fi
              fi
            '
        """.trimIndent()
    }

    fun getStatusSummary(): String {
        val count = rootfsDir.listFiles()?.size ?: 0
        val hw = probeAarch64Capabilities()
        return if (isFullUbuntuInstalled()) {
            "Ubuntu 24.04 aarch64 pronto ($count pastas) · ${hw.shortBadge()}"
        } else {
            "Ubuntu Kotlin aarch64 ativo (ART/NDK/PRoot) · ${hw.shortBadge()}"
        }
    }

    fun installFullUbuntuBaseArm64(onProgress: (Int, String) -> Unit) {
        initSkeletonIfNeeded()
        val archiveFile = File(containerMetaDir, "ubuntu-base-24.04.1-base-arm64.tar.gz")
        val partFile = File(containerMetaDir, "ubuntu-base-arm64.part")

        onProgress(5, "Conectando em cdimage.ubuntu.com (Ubuntu 24.04 ARM64)...")
        val conn = (URL(UBUNTU_BASE_ARM64_URL).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20000
            readTimeout = 45000
        }
        conn.connect()
        if (conn.responseCode !in 200..299) {
            throw Exception("HTTP ${conn.responseCode} ao baixar Ubuntu Base ARM64")
        }
        val total = conn.contentLengthLong
        conn.inputStream.use { inp ->
            FileOutputStream(partFile).use { out ->
                val buf = ByteArray(16384)
                var got = 0L
                var lastTick = 0L
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    got += n
                    val now = System.currentTimeMillis()
                    if (now - lastTick > 250) {
                        lastTick = now
                        val mb = got / (1024 * 1024)
                        val pct = if (total > 0) ((got * 60) / total).toInt().coerceIn(5, 65) else 35
                        onProgress(pct, "Baixando Ubuntu 24.04 ARM64: ${mb} MB...")
                    }
                }
            }
        }
        if (archiveFile.exists()) archiveFile.delete()
        if (!partFile.renameTo(archiveFile)) {
            partFile.copyTo(archiveFile, overwrite = true)
            partFile.delete()
        }

        onProgress(70, "Extraindo rootfs tar.gz no ext4 do Android...")
        var extractedFiles = 0
        archiveFile.inputStream().use { fis ->
            GZIPInputStream(BufferedInputStream(fis, 32768)).use { gzis ->
                extractedFiles = extractTarStream(gzis, rootfsDir) { count ->
                    if (count % 250 == 0) {
                        onProgress((70 + (count / 200)).coerceAtMost(96), "Extraindo arquivos Ubuntu: $count...")
                    }
                }
            }
        }
        initSkeletonIfNeeded()
        writeProotMetadata()
        onProgress(100, "Ubuntu 24.04 ARM64 instalado ($extractedFiles entradas)!")
    }

    private fun extractTarStream(
        input: InputStream,
        destRoot: File,
        onEntry: (Int) -> Unit
    ): Int {
        val header = ByteArray(512)
        val rootCanonical = destRoot.canonicalPath + File.separator
        var pendingLongName: String? = null
        var pendingLongLink: String? = null
        var count = 0

        while (true) {
            val readHdr = readFully(input, header)
            if (readHdr == 0 || isZeroBlock(header)) break

            val rawName = parseTarString(header, 0, 100)
            val mode = parseOctal(header, 100, 8)
            val size = parseOctal(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()
            val linkName = pendingLongLink ?: parseTarString(header, 157, 100)
            val prefix = parseTarString(header, 345, 155)
            val fullName = pendingLongName ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
            pendingLongName = null
            pendingLongLink = null

            if (typeFlag == 'L' || typeFlag == 'K') {
                val metaBytes = ByteArray(size.toInt().coerceIn(0, 65536))
                readFully(input, metaBytes)
                skipPadding(input, size)
                val str = String(metaBytes).trimEnd('\u0000', '\n', '\r')
                if (typeFlag == 'L') pendingLongName = str else pendingLongLink = str
                continue
            }

            if (typeFlag == 'x' || typeFlag == 'g') {
                val paxBytes = ByteArray(size.toInt().coerceIn(0, 65536))
                readFully(input, paxBytes)
                skipPadding(input, size)
                val paxText = String(paxBytes)
                for (line in paxText.lines()) {
                    val sp = line.indexOf(' ')
                    if (sp > 0) {
                        val kv = line.substring(sp + 1)
                        if (kv.startsWith("path=")) pendingLongName = kv.removePrefix("path=")
                        if (kv.startsWith("linkpath=")) pendingLongLink = kv.removePrefix("linkpath=")
                    }
                }
                continue
            }

            val cleanRel = fullName.replace('\\', '/').trimStart('.', '/')
            if (cleanRel.isEmpty() || cleanRel.contains("..")) {
                skipDataAndPadding(input, size)
                continue
            }

            val targetFile = File(destRoot, cleanRel)
            if (!targetFile.canonicalPath.startsWith(rootCanonical) && targetFile.canonicalPath != destRoot.canonicalPath) {
                skipDataAndPadding(input, size)
                continue
            }

            when (typeFlag) {
                '5' -> targetFile.mkdirs()
                '2' -> {
                    targetFile.parentFile?.mkdirs()
                    if (targetFile.exists()) targetFile.delete()
                    try {
                        Os.symlink(linkName, targetFile.absolutePath)
                    } catch (_: Throwable) {
                        // Alguns sistemas de arquivo ignoram symlink; ignora sem abortar extracao
                    }
                }
                '0', '\u0000' -> {
                    targetFile.parentFile?.mkdirs()
                    FileOutputStream(targetFile).use { out ->
                        val buf = ByteArray(16384)
                        var rem = size
                        while (rem > 0) {
                            val chunk = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                            if (chunk <= 0) throw EOFException("Tar truncado")
                            out.write(buf, 0, chunk)
                            rem -= chunk
                        }
                    }
                    skipPadding(input, size)
                    if ((mode and 64L) != 0L) {
                        targetFile.setExecutable(true, false)
                    }
                }
                else -> skipDataAndPadding(input, size)
            }
            count++
            onEntry(count)
        }
        return count
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var offset = 0
        while (offset < buf.size) {
            val n = input.read(buf, offset, buf.size - offset)
            if (n < 0) return if (offset == 0) 0 else throw EOFException("Header tar incompleto")
            offset += n
        }
        return offset
    }

    private fun skipPadding(input: InputStream, size: Long) {
        val mod = (size % 512L).toInt()
        if (mod > 0) {
            var rem = (512 - mod).toLong()
            while (rem > 0) {
                val skipped = input.skip(rem)
                if (skipped <= 0) {
                    if (input.read() < 0) break
                    rem--
                } else {
                    rem -= skipped
                }
            }
        }
    }

    private fun skipDataAndPadding(input: InputStream, size: Long) {
        var rem = size
        val buf = ByteArray(8192)
        while (rem > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
            if (n <= 0) break
            rem -= n
        }
        skipPadding(input, size)
    }

    private fun isZeroBlock(buf: ByteArray): Boolean = buf.all { it == 0.toByte() }

    private fun parseTarString(buf: ByteArray, offset: Int, len: Int): String {
        var end = offset
        val limit = offset + len
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset)
    }

    private fun parseOctal(buf: ByteArray, offset: Int, len: Int): Long {
        val raw = parseTarString(buf, offset, len).trim()
        if (raw.isEmpty()) return 0L
        return raw.toLongOrNull(8) ?: 0L
    }
}
