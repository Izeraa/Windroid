package org.wayland.commoncore

/** Preset de modelo utilizado pelos dois aplicativos. */
data class QwenPreset(
    val label: String,
    val modelFileName: String,
    val outputLlamafileName: String,
    val url: String
)

data class HardwareOption(val label: String, val backend: String, val gpuLayers: Int)
data class PerfOption(val label: String, val mode: String, val contextSize: Int)
data class RunModeOption(val label: String, val mode: String)

/** Catálogo sem dependência de Activity, Service ou interface Android. */
object ModelCatalog {
    val qwenPresets = listOf(
        QwenPreset("Qwen 2.5 Coder 0.5B (~420 MB · Código)", "qwen2.5-coder-0.5b-instruct-q5_k_m.gguf", "Qwen-Coder-0.5B.llamafile", "https://huggingface.co/Qwen/Qwen2.5-Coder-0.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-0.5b-instruct-q5_k_m.gguf"),
        QwenPreset("Qwen 3 0.6B (~640 MB · Texto)", "Qwen3-0.6B-Q8_0.gguf", "Qwen3-0.6B.llamafile", "https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q8_0.gguf"),
        QwenPreset("Qwen 2.5 0.5B Instruct (~400 MB · Texto)", "qwen2.5-0.5b-instruct-q4_k_m.gguf", "Qwen2.5-0.5B.llamafile", "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf"),
        QwenPreset("Llama 3.2 1B Instruct (~770 MB · Texto)", "Llama-3.2-1B-Instruct-Q4_K_M.gguf", "Llama-3.2-1B.llamafile", "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf"),
        QwenPreset("Gemma 3 1B IT (~806 MB · Texto)", "gemma-3-1b-it-Q4_K_M.gguf", "Gemma-3-1B.llamafile", "https://huggingface.co/unsloth/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_K_M.gguf"),
        QwenPreset("Qwen 2.5 Coder 1.5B (~1.0 GB · Código)", "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf", "Qwen2.5-Coder-1.5B.llamafile", "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf"),
        QwenPreset("Qwen 2.5 1.5B Instruct (~1.0 GB · Texto)", "qwen2.5-1.5b-instruct-q4_k_m.gguf", "Qwen2.5-1.5B.llamafile", "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"),
        QwenPreset("SmolLM2 1.7B Instruct (~1.0 GB · Texto)", "smollm2-1.7b-instruct-q4_k_m.gguf", "SmolLM2-1.7B.llamafile", "https://huggingface.co/HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF/resolve/main/smollm2-1.7b-instruct-q4_k_m.gguf"),
        QwenPreset("Qwen 3 1.7B (~1.2 GB · Texto)", "Qwen_Qwen3-1.7B-Q4_K_M.gguf", "Qwen3-1.7B.llamafile", "https://huggingface.co/bartowski/Qwen_Qwen3-1.7B-GGUF/resolve/main/Qwen_Qwen3-1.7B-Q4_K_M.gguf"),
        QwenPreset("Qwen 2.5 3B Instruct (~1.9 GB · Texto)", "qwen2.5-3b-instruct-q4_k_m.gguf", "Qwen2.5-3B.llamafile", "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf"),
        QwenPreset("Llama 3.2 3B Instruct (~2.0 GB · Texto)", "Llama-3.2-3B-Instruct-Q4_K_M.gguf", "Llama-3.2-3B.llamafile", "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf"),
        QwenPreset("SD-Turbo Imagem q4_0 (~1.8 GB · Imagem)", "sd_turbo_q4_0.gguf", "SD-Turbo-q4_0.llamafile", "https://huggingface.co/samoudi/sd-turbo-gguf/resolve/main/sd_turbo_q4_0.gguf"),
        QwenPreset("SD-Turbo Imagem q8_0 (~2.1 GB · Imagem)", "sd_turbo_q8_0.gguf", "SD-Turbo-q8_0.llamafile", "https://huggingface.co/samoudi/sd-turbo-gguf/resolve/main/sd_turbo_q8_0.gguf"),
        QwenPreset("Modelos Pesados: Qwen 2.5 Coder 3B f16 (~6.2 GB · Código)", "Qwen2.5-Coder-3B-Instruct-f16.gguf", "Qwen2.5-Coder-3B-f16.llamafile", "https://huggingface.co/bartowski/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-3B-Instruct-f16.gguf"),
        QwenPreset("Modelos Pesados: DeepSeek Coder 6.7B Q3_K_L (~3.3 GB · Código)", "deepseek-coder-6.7b-instruct-Q3_K_L.gguf", "Deepseek-Coder-6.7B-Q3_K_L.llamafile", "https://huggingface.co/second-state/Deepseek-Coder-6.7B-Instruct-GGUF/resolve/main/deepseek-coder-6.7b-instruct-Q3_K_L.gguf"),
        QwenPreset("Modelos Pesados: Qwen 2.5 Coder 7B f16 (~15.2 GB · Código)", "Qwen2.5-Coder-7B-Instruct-f16.gguf", "Qwen2.5-Coder-7B-f16.llamafile", "https://huggingface.co/bartowski/Qwen2.5-Coder-7B-Instruct-GGUF/resolve/main/Qwen2.5-Coder-7B-Instruct-f16.gguf"),
        QwenPreset("URL Personalizada (.gguf / .llamafile)", "custom-model.gguf", "custom-model.llamafile", "")
    )

    val hardwareOptions = listOf(
        HardwareOption("Somente CPU (--gpu disable · Padrão Android)", "disable", 0),
        HardwareOption("GPU automática + CPU (--gpu auto)", "auto", 20)
    )

    val perfOptions = listOf(
        PerfOption("Equilibrado (metade threads · ctx 2048)", "balanced", 2048),
        PerfOption("Econômico (1 thread · ctx 1024)", "eco", 1024),
        PerfOption("Alto Desempenho (todas threads · ctx 4096)", "high", 4096),
        PerfOption("Máximo (todas threads · ctx 8192)", "max", 8192)
    )

    val runModeOptions = listOf(
        RunModeOption("Rodar via Termux Nativo (llama-server ARM64 · Sem PHDR)", "termux_llama_server"),
        RunModeOption("Rodar .llamafile Direto (sh ./nome.llamafile --server)", "llamafile_sh"),
        RunModeOption("Rodar .llamafile pelo Container Ubuntu 24.04 (aarch64 PRoot)", "ubuntu_container")
    )
}
