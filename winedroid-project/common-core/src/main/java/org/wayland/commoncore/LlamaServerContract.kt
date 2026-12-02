package org.wayland.commoncore

object LlamaServerContract {
    const val DEFAULT_PORT = 8080
    const val HEALTH_PATH = "/health"
    const val MODELS_PATH = "/v1/models"
    const val CHAT_COMPLETIONS_PATH = "/v1/chat/completions"

    fun baseUrl(host: String = "127.0.0.1", port: Int = DEFAULT_PORT): String {
        require(port in 1..65535) { "Porta inválida" }
        return "http://$host:$port"
    }

    fun adbForwardCommand(hostPort: Int = 18080, devicePort: Int = DEFAULT_PORT): String {
        require(hostPort in 1..65535 && devicePort in 1..65535)
        return "adb forward tcp:$hostPort tcp:$devicePort"
    }

    fun grifoBaseUrl(hostPort: Int = 18080): String {
        require(hostPort in 1..65535)
        return "http://127.0.0.1:$hostPort"
    }
}

data class LlamafileLaunchRequest(
    val executablePath: String,
    val workingDirectory: String,
    val port: Int = LlamaServerContract.DEFAULT_PORT,
    val bindAddress: String = "127.0.0.1"
) {
    init {
        require(executablePath.isNotBlank())
        require(workingDirectory.isNotBlank())
        require(port in 1024..65535)
        require(bindAddress == "127.0.0.1" || bindAddress == "0.0.0.0")
    }

    fun command(): List<String> = listOf(
        "sh", executablePath, "--server", "--nobrowser",
        "--host", bindAddress, "--port", port.toString()
    )
}
