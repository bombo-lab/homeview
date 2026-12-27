package com.bombo.homeview.source

import org.springframework.boot.context.properties.ConfigurationProperties
import java.nio.file.Path
import java.time.Duration

/** SPEC 7.1 앱 설정. 값은 application.yaml에 둔다. */
@ConfigurationProperties("homeview")
data class HomeviewProperties(
    val dockerUrl: String,
    val prometheusUrl: String,
    val hostFile: Path,
    val sourceTimeout: Duration,
    val hostStaleAfter: Duration,
    val cacheTtl: Duration,
)
