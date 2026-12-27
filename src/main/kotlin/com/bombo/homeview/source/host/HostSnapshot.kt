package com.bombo.homeview.source.host

import java.time.OffsetDateTime

/** 수집기가 쓰는 호스트 파일 (SPEC 3.1). */
data class HostSnapshot(
    val snapshotAt: OffsetDateTime,
    val hostname: String,
    val listeners: List<HostListener>,
    val services: List<HostService>,
    val routes: List<HostRoute> = emptyList(),
)

data class HostListener(
    val proto: String,
    val address: String,
    val port: Int,
    val process: String?,
    val pid: Long?,
    val unit: String?,
)

data class HostService(val unit: String, val active: String, val sub: String, val description: String? = null)

/** Nginx 컨테이너 [proxy]가 [domain] 요청을 [upstream](`호스트:포트`)으로 넘긴다. */
data class HostRoute(val domain: String, val upstream: String, val proxy: String)
