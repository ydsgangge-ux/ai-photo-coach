package com.customcamera.app.coach.cloud

/** One cloud AI service preset; all are OpenAI-compatible chat completions endpoints. */
data class CloudPreset(
    val id: String,
    val title: String,
    val baseUrl: String,
    val model: String,
    /** False for text-only models: the request then describes the frame instead of sending it. */
    val vision: Boolean = true,
)

/** Model names checked against provider docs in December 2026. */
object CloudPresets {
    val all: List<CloudPreset> = listOf(
        CloudPreset(
            id = "qwen",
            title = "Qwen3-VL Plus (DashScope)",
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            model = "qwen3-vl-plus",
        ),
        CloudPreset(
            id = "zhipu",
            title = "GLM-5V Turbo (Zhipu)",
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            model = "glm-5v-turbo",
        ),
        CloudPreset(
            id = "kimi",
            title = "Kimi K3.1 Pro (Moonshot)",
            baseUrl = "https://api.moonshot.cn/v1",
            model = "kimi-k3.1-pro",
        ),
        CloudPreset(
            id = "minimax",
            title = "MiniMax M4",
            baseUrl = "https://api.minimaxi.com/v1",
            model = "MiniMax-M4",
        ),
        CloudPreset(
            id = "hunyuan",
            title = "Tencent Hunyuan Hy4 (TokenHub)",
            baseUrl = "https://tokenhub.tencentmaas.com/v1",
            model = "hy4-flash",
        ),
        CloudPreset(
            id = "deepseek",
            title = "DeepSeek V4.1 Flash",
            baseUrl = "https://api.deepseek.com/v1",
            model = "deepseek-flash",
            vision = true,
        ),
    )

    fun byId(id: String?): CloudPreset? = all.firstOrNull { it.id == id }
}

/** Resolved cloud settings for one request. */
data class CloudConfig(
    val providerId: String,
    val baseUrl: String,
    val model: String,
    val apiKey: String,
    val vision: Boolean,
) {
    val configured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && apiKey.isNotBlank()
}
