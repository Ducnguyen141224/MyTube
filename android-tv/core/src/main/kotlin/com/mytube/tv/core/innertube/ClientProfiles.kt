package com.mytube.tv.core.innertube

import com.mytube.tv.core.net.HttpClient
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put

/** Authentication attached to InnerTube calls. */
sealed interface InnerTubeAuth {
    /** TV OAuth 2.0 Bearer access token. */
    data class Bearer(val token: String) : InnerTubeAuth

    /** youtube.com cookie session (optional, kept for compatibility). */
    data class Cookies(val cookies: Map<String, String>, val pageId: String? = null) : InnerTubeAuth
}

/** Exact InnerTube client profiles matching Stream-Tube-Desktop `src/api/streams.rs` & `innertube.rs`. */
enum class ClientProfile(
    val clientName: String,
    val clientId: String,
    val clientVersion: String,
    val userAgent: String,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val osName: String? = null,
    val osVersion: String? = null,
    val androidSdkVersion: Int? = null,
) {
    WEB(
        clientName = "WEB",
        clientId = "1",
        clientVersion = "2.20251120.01.00",
        userAgent = HttpClient.BROWSER_UA,
    ),
    VISIONOS(
        clientName = "VISIONOS",
        clientId = "101",
        clientVersion = "1.02",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
        deviceMake = "Apple",
        deviceModel = "RealityDevice17,1",
        osName = "visionOS",
        osVersion = "26.5.23O471",
    ),
    IOS(
        clientName = "IOS",
        clientId = "5",
        clientVersion = "20.10.4",
        userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        deviceMake = "Apple",
        deviceModel = "iPhone16,2",
        osName = "iPhone",
        osVersion = "18.3.2.22D82",
    ),
    ANDROID_VR(
        clientName = "ANDROID_VR",
        clientId = "28",
        clientVersion = "1.65.10",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        deviceMake = "Oculus",
        deviceModel = "Quest 3",
        osName = "Android",
        osVersion = "12L",
        androidSdkVersion = 32,
    ),
    ANDROID(
        clientName = "ANDROID",
        clientId = "3",
        clientVersion = "20.10.38",
        userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip",
        osName = "Android",
        osVersion = "11",
        androidSdkVersion = 30,
    ),
    TVHTML5_V5(
        clientName = "TVHTML5",
        clientId = "7",
        clientVersion = "5.20251120",
        userAgent = "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
        deviceMake = "Samsung",
        deviceModel = "UKS9800",
        osName = "Tizen",
        osVersion = "2.4.0",
    ),
    TVHTML5_V7(
        clientName = "TVHTML5",
        clientId = "7",
        clientVersion = "7.20251120.13.00",
        userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
    );

    fun writeToClientObject(
        builder: JsonObjectBuilder,
        language: String,
        region: String,
        visitorData: String? = null,
    ) {
        builder.put("clientName", clientName)
        builder.put("clientVersion", clientVersion)
        builder.put("hl", language)
        builder.put("gl", region)
        if (this != WEB && this != TVHTML5_V7) {
            builder.put("userAgent", userAgent)
        }
        deviceMake?.let { builder.put("deviceMake", it) }
        deviceModel?.let { builder.put("deviceModel", it) }
        osName?.let { builder.put("osName", it) }
        osVersion?.let { builder.put("osVersion", it) }
        androidSdkVersion?.let { builder.put("androidSdkVersion", it) }
        if (!visitorData.isNullOrBlank()) {
            builder.put("visitorData", visitorData)
        }
    }
}
